"""Jarvis 知识库离线备份、校验和隔离恢复演练。用法见 docs/backup.md。"""

from __future__ import annotations

import argparse
import contextlib
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import time
import uuid
from datetime import datetime, timezone

# 不保留访问凭据。保留应用、账号和模型标识，供关联资料、审批和审计恢复。
REDACT = {
    "account": {"password_hash": "'!RESET_REQUIRED!'"},
    "knowledge_model": {"secret": "NULL", "enabled": "false"},
    "knowledge_application": {"app_key_digest": "decode(repeat('00',32),'hex')", "enabled": "false"},
}
EXCLUDE = {"kb_app_key", "collaboration_ticket", "collaboration_link"}
CORE = {"account", "knowledge_application", "knowledge_base", "knowledge_document", "knowledge_document_chunk",
        "knowledge_file", "knowledge_file_version", "knowledge_model", "flyway_schema_history"}
NAME = re.compile(r"[a-z_][a-z_0-9]{0,62}")
SHA = re.compile("[a-f0-9]{64}")
FORMAT = "jarvis-knowledge-1"


def checked(condition, message):
    if not condition:
        raise ValueError(message)


def run(cmd, *, source=None, output=None, env=None):
    # 不把连接信息、原始 COPY 行或数据库报错上下文写进备份日志。
    process = subprocess.run(cmd, stdin=source or subprocess.DEVNULL,
                             stdout=output or subprocess.PIPE, stderr=subprocess.PIPE, env=env)
    if process.returncode:
        error = process.stderr.decode(errors="replace")
        state = re.search(r"(?:ERROR|FATAL|error):\s+([^\n]+)", error)
        brief = state[1].strip().split("DETAIL:")[0][:120] if state else "检查连接、权限和工具版本"
        if re.search(r"password|secret|credential|token|https?://|COPY .*line", brief, re.I):
            brief = "请检查凭据和数据格式"
        raise RuntimeError(f"{cmd[0]} 执行失败 ({process.returncode})，{brief}")
    return process.stdout or b""


class Database:
    def __init__(self, user, database, container=None, drill=False):
        checked(re.fullmatch(r"[A-Za-z_][A-Za-z_0-9-]*", user) and re.fullmatch(r"[A-Za-z_][A-Za-z_0-9-]*", database),
                "请提供简单的 PostgreSQL 库名及用户名")
        self.prefix = []
        self.env = os.environ.copy()
        if container:
            checked(re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9_.-]+", container), "数据库容器名称不合法")
            self.prefix = ["docker", "exec", "-i"]
            if not drill and os.getenv("PGPASSWORD"):
                self.prefix += ["-e", "PGPASSWORD"]
            self.prefix.append(container)
        self.options = ["-w", "-U", user, "-d", database]
        self.sql_cmd = self.prefix + ["psql", "-XqAt", "-v", "ON_ERROR_STOP=1"] + self.options
        self.snapshot = None

    @contextlib.contextmanager
    def consistent(self):
        # 保持导出事务活跃，直至各个只读连接完成转储和清单生成。
        with subprocess.Popen(self.sql_cmd, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                              stderr=subprocess.DEVNULL, env=self.env) as session:
            try:
                session.stdin.write(b"BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;\nSELECT pg_export_snapshot();\n")
                session.stdin.flush()
                self.snapshot = session.stdout.readline().decode("ascii").strip()
                checked(re.fullmatch("[0-9A-Fa-f-]+", self.snapshot), "无法创建 PostgreSQL 一致性快照")
                yield
            finally:
                self.snapshot = None
                session.stdin.close()
                session.wait(timeout=30)

    def sql(self, sql, *, source=None, output=None):
        if self.snapshot:
            sql = ("BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY; SET TRANSACTION SNAPSHOT '"
                   + self.snapshot + "'; " + sql + "; COMMIT;")
        return run(self.sql_cmd + ["-c", sql], source=source, output=output, env=self.env).decode("utf-8").strip()

    def tables(self):
        tables = set(self.sql("SELECT tablename FROM pg_tables WHERE schemaname='public'").splitlines())
        checked(CORE <= tables and all(NAME.fullmatch(name) for name in tables),
                "需要独立的 Jarvis 知识库 public 模式，表名只接受小写英文、数字和下划线")
        return tables

    def counts(self, tables, private):
        return json.loads(self.sql("SELECT json_object_agg(t,n) FROM ("+" UNION ALL ".join(
            f"""SELECT '{name}' AS t, count(*) AS n FROM public."{name}" """
            for name in sorted(tables) if private or name not in EXCLUDE) + ") x"))

    def files(self, tables):
        # 旧路径与历史版本按实际对象去重，回收站原件在清空前仍属于备份范围。
        sql = """
            SELECT owner_account_id, coalesce(object_id,id), legacy_knowledge_base_id, storage_bucket, size_bytes, sha256
            FROM public.knowledge_file
            UNION
            SELECT f.owner_account_id, v.object_id, v.legacy_knowledge_base_id, v.storage_bucket, v.size_bytes, v.sha256
            FROM public.knowledge_file_version v JOIN public.knowledge_file f ON f.id=v.file_id
        """
        if "kb_trash_record" in tables:
            sql += """
                UNION
                SELECT t.owner_id,coalesce(r.body->>'object_id',r.body->>'id')::uuid,
                       (r.body->>'legacy_knowledge_base_id')::uuid,r.body->>'storage_bucket',
                       (r.body->>'size_bytes')::bigint,r.body->>'sha256'
                  FROM public.kb_trash t JOIN public.kb_trash_record r ON r.entry_id=t.id
                 WHERE r.relation_name IN ('knowledge_file','knowledge_file_version')
            """
        return [json.loads(line) for line in self.sql(
            "SELECT json_build_array(a,b,c,d,e,f) FROM ("+sql+") o(a,b,c,d,e,f) ORDER BY a,b,c,d").splitlines()]

    def dump(self, folder, tables, private):
        flags = [] if private else ["--exclude-table-data=public."+name for name in sorted((REDACT.keys() | EXCLUDE) & tables)]
        with (folder/"database.dump").open("xb") as stream:
            run(self.prefix + ["pg_dump", "-Fc", "--no-owner", "--no-acl", "--schema=public",
                               "--snapshot="+self.snapshot] + self.options + flags, output=stream, env=self.env)
        if private:
            return {}
        saved = {}
        for table, replacements in REDACT.items():
            cols = self.sql(f"""SELECT attname FROM pg_attribute WHERE attrelid='public.{table}'::regclass
                   AND attnum>0 AND NOT attisdropped AND attgenerated='' ORDER BY attnum""").splitlines()
            checked(replacements.keys() <= set(cols) and all(NAME.fullmatch(c) for c in cols),
                    f"{table} 字段与已知脱敏规则不符")
            fields = ",".join(replacements.get(c, '"'+c+'"') for c in cols)
            with (folder/(table+".copy")).open("xb") as stream:
                self.sql(f'COPY (SELECT {fields} FROM public."{table}") TO STDOUT', output=stream)
            saved[table] = cols
        return saved

    def restore(self, folder, data):
        self.sql("CREATE EXTENSION IF NOT EXISTS vector WITH SCHEMA public")
        for part in ["pre-data", "data", "post-data"]:
            with (folder/"database.dump").open("rb") as dump:
                run(self.prefix + ["pg_restore", "--schema=public", "--exit-on-error", "--no-owner", "--no-acl", "--section="+part]
                    + self.options, source=dump)
            if part == "data":
                for table, cols in data["columns"].items():
                    checked(table in REDACT and all(NAME.fullmatch(c) for c in cols), "恢复清单字段异常")
                    columns = ",".join('"'+c+'"' for c in cols)
                    with (folder/(table+".copy")).open("rb") as stream:
                        self.sql(f'COPY public."{table}" ({columns}) FROM STDIN', source=stream)
                # 只在演练副本中转换对象存储定位。此时触发器尚未安装，不改变任务和用量。
                self.sql("""UPDATE public.knowledge_file SET storage_bucket=NULL WHERE storage_bucket IS NOT NULL;
                            UPDATE public.knowledge_file_version SET storage_bucket=NULL WHERE storage_bucket IS NOT NULL""")
                if "kb_trash_record" in data["counts"]:
                    self.sql("""UPDATE public.kb_trash_record SET body=body-'storage_bucket'
                                WHERE relation_name IN ('knowledge_file','knowledge_file_version')""")
        tables = self.tables()
        checked(self.counts(tables, data["private"]) == data["counts"], "恢复后表的行数与备份不一致")
        if not data["private"]:
            for table in EXCLUDE & tables:
                checked(self.sql(f"SELECT count(*) FROM public.{table}") == "0", "恢复副本中检测到本应排除的凭据")
            checked(self.sql("""SELECT NOT EXISTS (SELECT FROM public.knowledge_model WHERE secret IS NOT NULL OR enabled)
                    AND NOT EXISTS (SELECT FROM public.account WHERE password_hash<>'!RESET_REQUIRED!')
                    AND NOT EXISTS (SELECT FROM public.knowledge_application WHERE enabled OR
                        app_key_digest<>decode(repeat('00',32),'hex'))""") == "t", "恢复后的凭据脱敏检查失败")
        checked(self.sql("SELECT '[1,0]'::vector <=> '[1,0]'::vector") == '0', "pgvector 不可用")
        return self.files(tables)


def local_and_remote(row):
    owner, obj, legacy, bucket, size, digest = row
    owner, obj = str(uuid.UUID(owner)), str(uuid.UUID(obj))
    if legacy:
        key = f"{uuid.UUID(legacy)}/{obj}"
        return key, "knowledge-documents/"+key
    return f"files/{owner}/{obj}", f"knowledge-files/{owner}/{obj}"


def sha(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def download(rows, folder):
    client = None
    source = os.getenv("KB_BACKUP_FILE_ROOT")
    buckets = set(filter(None, os.getenv("KB_BACKUP_S3_BUCKETS","").split(",")))
    entries = {}
    for row in rows:
        local, key = local_and_remote(row)
        target = folder/"objects"/local
        if local in entries:
            checked(entries[local]["bucket"] == row[3] and entries[local]["bytes"] == row[4],
                    "对象路径冲突，不能安全恢复到本地目录")
            continue
        target.parent.mkdir(parents=True,exist_ok=True)
        with target.open("xb") as stream:
            if row[3]:
                checked(row[3] in buckets, "数据库中的对象存储桶未被显式纳入此次备份")
                if client is None:
                    import boto3
                    from botocore.config import Config
                    client = boto3.client("s3", endpoint_url=os.environ["KB_BACKUP_S3_ENDPOINT"],
                            aws_access_key_id=os.environ["AWS_ACCESS_KEY_ID"],
                            aws_secret_access_key=os.environ["AWS_SECRET_ACCESS_KEY"],
                            aws_session_token=os.getenv("AWS_SESSION_TOKEN"),
                            region_name=os.getenv("AWS_DEFAULT_REGION","us-east-1"),
                            config=Config(signature_version="s3v4", s3={"addressing_style":"path"}))
                client.download_fileobj(row[3],key,stream)
            else:
                checked(source, "本地原件需要 KB_BACKUP_FILE_ROOT")
                root = Path(source).resolve(strict=True)
                path = (root/local).resolve(strict=True)
                checked(path == root/local and path.is_file(), "本地原件路径包含异常链接")
                with path.open("rb") as raw:
                    shutil.copyfileobj(raw,stream)
        digest = sha(target)
        checked(target.stat().st_size==row[4] and (not row[5] or digest==row[5].lower()),"原件大小或内容摘要不一致")
        entries[local] = {"bytes":row[4],"sha256":digest,"bucket":row[3]}
    return entries


def check_objects(rows, folder, data):
    actual = {}
    for row in rows:
        local = local_and_remote(row)[0]
        checked(row[3] is None, "演练库还存在外部原件引用")
        if local not in actual:
            item = data["objects"][local]
            target = folder/local
            checked(target.stat().st_size == item["bytes"] == row[4] and sha(target) == item["sha256"],
                    "恢复原件校验失败")
            actual[local] = True
    checked(actual.keys() == data["objects"].keys(), "恢复后的原件清单不匹配")


def backup(folder, private=False):
    if private:
        print("私有灾备模式将保存全部数据库凭据字段。请仅使用受限的加密存储。", file=sys.stderr, flush=True)
    source = Database(os.environ["KB_BACKUP_DB_USER"],os.environ["KB_BACKUP_DB"],os.getenv("KB_BACKUP_PG_CONTAINER"))
    folder.mkdir(mode=0o700,parents=True,exist_ok=False)
    # 未成功输出 manifest.json 的目录不会被视为可恢复备份。
    with source.consistent():
        tables = source.tables()
        data = {
            "format":FORMAT,
            "private":private,
            "created":datetime.now(timezone.utc).isoformat(),
            "postgres":int(source.sql("SHOW server_version_num"))//10000,
            "vector":source.sql("SELECT extversion FROM pg_extension WHERE extname='vector'"),
            "counts":source.counts(tables, private),
            "columns":source.dump(folder, tables, private),
        }
        rows=source.files(tables)
    # 提取对象期间原件若被清理，下载失败会阻止备份发布。
    data["objects"]=download(rows,folder)
    data["database"]={path.name:sha(path) for path in folder.iterdir() if path.is_file()}
    (folder/"manifest.json").write_text(json.dumps(data,ensure_ascii=False,sort_keys=True,indent=2),encoding="utf8")
    verify(folder)
    print(f"备份已完成，{len(tables)} 张表，{len(data['objects'])} 个原件，目录 {folder}",flush=True)


def verify(folder):
    folder=folder.resolve(strict=True)
    data=json.loads((folder/"manifest.json").read_text(encoding="utf8"))
    checked(data["format"]==FORMAT and data["vector"], "备份格式不符")
    checked(isinstance(data["private"], bool), "未标识凭据模式")
    copies = set() if data["private"] else REDACT.keys()
    checked(set(data["columns"]) == copies and
            set(data["database"]) == {"database.dump"} | {k+".copy" for k in copies}, "数据库备份清单不完整")
    for name,checksum in data["database"].items():
        path=folder/name
        checked(path.resolve(strict=True)==path and SHA.fullmatch(checksum) and sha(path)==checksum,
                "数据库转储或脱敏表校验失败")
    for name,item in data["objects"].items():
        checked(re.fullmatch(r"(files/)?[a-f0-9-]{36}/[a-f0-9-]{36}",name), "清单中原件路径非法")
        path=folder/"objects"/name
        checked(path.resolve(strict=True)==path and path.stat().st_size==item["bytes"] and sha(path)==item["sha256"],
                "备份中的原件与清单不符")
    return data


@contextlib.contextmanager
def isolated_postgres(image, keep):
    # 随机名称、新建数据库卷、不挂宿主目录、不开放网络。只按照新容器的完整 ID 结束本次演练。
    name="jarvis-drill-"+uuid.uuid4().hex
    command=["docker","run","--pull","never","--network","none","--name",name,"--rm",
             "-e","POSTGRES_HOST_AUTH_METHOD=trust","-d",image,"postgres","-c","listen_addresses="]
    container=run(command).decode("ascii").strip()
    checked(SHA.fullmatch(container),"容器标识无效")
    retained=False
    try:
        db=Database("postgres","postgres",container,True)
        for _ in range(90):
            time.sleep(1)
            try:
                if run(["docker","exec",container,"cat","/proc/1/comm"]).strip()==b"postgres" and db.sql("SELECT 1")=="1":
                    break
            except RuntimeError:
                continue
        else:
            raise RuntimeError("临时 PostgreSQL 未就绪")
        yield db
        if keep:
            print("保留隔离容器供检查，停止该容器会自动删除其临时卷。容器名称 "+name,flush=True)
            retained=True
    finally:
        if not retained:
            run(["docker","stop","--time","10",container])


def drill(folder,image,keep_at=None):
    data=verify(folder)
    checked(re.fullmatch("[A-Za-z0-9][A-Za-z0-9:_.@/-]*",image),"演练镜像名称无效")
    with contextlib.ExitStack() as cleanup:
        if keep_at:
            target=keep_at
            target.mkdir(mode=0o700,parents=True,exist_ok=False)
        else:
            target=Path(cleanup.enter_context(tempfile.TemporaryDirectory(prefix="jarvis-drill-")))
        for relative in data["objects"]:
            destination=target/relative
            destination.parent.mkdir(parents=True,exist_ok=True)
            with (folder/"objects"/relative).open("rb") as raw, destination.open("xb") as out:
                shutil.copyfileobj(raw,out)
        if data["private"]:
            print("演练包含数据库凭据。请限制对容器和原件目录的访问。", file=sys.stderr, flush=True)
        with isolated_postgres(image,keep_at is not None) as db:
            checked(int(db.sql("SHOW server_version_num"))//10000==data["postgres"],
                    "演练镜像与备份的 PostgreSQL 主版本不一致")
            restored=db.restore(folder,data)
            check_objects(restored,target,data)
        print(f"演练通过，核对 {len(data['counts'])} 张表、{len(data['objects'])} 个原件和 pgvector。",flush=True)


def main():
    os.umask(0o077)
    parser=argparse.ArgumentParser(description=__doc__)
    actions=parser.add_subparsers(dest="action",required=True)
    for name in ["backup","verify","drill","schedule"]:
        cmd=actions.add_parser(name)
        cmd.add_argument("folder",type=Path,help="备份目录，schedule 时为上级目录")
        if name in {"backup","schedule"}:
            cmd.add_argument("--private", action="store_true", help="保留全部数据库授权和密钥。仅在受限的加密存储上使用")
        if name in {"drill","schedule"}:
            cmd.add_argument("--image",default="pgvector/pgvector:pg18",help="本机已有的 pgvector 镜像")
        if name=="drill":
            cmd.add_argument("--keep-at",type=Path,help="使用新的本地原件目录并保留隔离容器供人工核验")
        if name=="schedule":
            cmd.add_argument("--every-hours",type=float,default=24)
            cmd.add_argument("--drill",action="store_true",help="每次备份后执行演练")
            cmd.add_argument("--cycles",type=int,default=0,help="默认 0 表示持续运行")
    args=parser.parse_args()
    if args.action=="backup":
        backup(args.folder, args.private)
    elif args.action=="verify":
        data = verify(args.folder)
        print("备份文件与清单一致，" + ("私有灾备模式" if data["private"] else "已脱敏"))
    elif args.action=="drill":
        drill(args.folder,args.image,args.keep_at)
    else:
        checked(0 < args.every_hours <= 24*365 and args.cycles>=0, "周期或次数不合法")
        round_no=0
        while args.cycles==0 or round_no<args.cycles:
            round_no+=1
            started=time.monotonic()
            name=datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ-")+uuid.uuid4().hex[:8]
            folder=args.folder/name
            try:
                backup(folder, args.private)
                if args.drill:
                    drill(folder,args.image)
            except Exception as exc:
                if args.cycles:
                    raise
                print(f"备份或演练失败，{folder}，{type(exc).__name__}",file=sys.stderr,flush=True)
            if not args.cycles or round_no<args.cycles:
                time.sleep(max(0,args.every_hours*3600-(time.monotonic()-started)))


if __name__=="__main__":
    try:
        main()
    except (ValueError,FileExistsError,FileNotFoundError,RuntimeError,KeyError) as error:
        print("操作失败，"+str(error),file=sys.stderr)
        sys.exit(1)
    except Exception as error:
        print("操作失败，请检查对象连接、凭据或文件权限。错误类型 "+type(error).__name__,file=sys.stderr)
        sys.exit(1)
