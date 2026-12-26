"""在项目根目录手工运行。新建三个无网络 PostgreSQL 实例与一个仅回环发布的 RustFS，全部使用合成数据。"""

from pathlib import Path
import os, tempfile, uuid, hashlib, secrets, sys, subprocess, time

import knowledge as k
import boto3
from botocore.config import Config


def fresh(n):
    return [str(uuid.uuid4()) for _ in range(n)]


def main():
    if not __debug__:
        raise RuntimeError('自测需要启用 Python 断言')
    for key in ['PGPASSWORD','AWS_SESSION_TOKEN']:
        os.environ.pop(key,None)
    os.environ.update(KB_BACKUP_DB_USER='postgres',KB_BACKUP_DB='postgres',RUSTFS_ACCESS_KEY=secrets.token_hex(8), RUSTFS_SECRET_KEY=secrets.token_hex(22))
    with tempfile.TemporaryDirectory() as tmpdir, k.isolated_postgres('pgvector/pgvector:pg18',False) as db:
        tmp=Path(tmpdir).absolute()
        os.environ.update(KB_BACKUP_PG_CONTAINER=db.prefix[-1], KB_BACKUP_FILE_ROOT=str(tmp))
        print("正在创建隔离数据库",flush=True)
        for path in sorted(Path('knowledge-base/src/main/resources/db/migration').glob('V*.sql'),key=lambda p:float(p.name[1:].split('_')[0])):
            try:
                with path.open('rb') as stream:
                    k.run(db.sql_cmd, source=stream)
            except Exception:
                print(path)
                raise
        db.sql('CREATE TABLE flyway_schema_history(installed_rank int)')
        assert 'knowledge_image_signature' in db.tables()
        assert db.sql("SELECT count(*) FROM sys_permission WHERE code='kb:storage'") == '1'
        owner,file,history,legacy,trash,trash_id=fresh(6)
        raw=b'local v2'
        prev=b's3 legacy version 1'
        deleted=b'deleted version'
        bucket='jarvis-synthetic'
        local=tmp/'files'/owner/file
        local.parent.mkdir(parents=True)
        local.write_bytes(raw)
        digest=lambda data:hashlib.sha256(data).hexdigest()
        db.sql(f"""
            INSERT INTO account(id,username,password_hash) VALUES('{owner}','test','fake-secret-account');
            INSERT INTO knowledge_application(owner_account_id,name,app_key_digest) VALUES('{owner}','A',decode(repeat('ab',32),'hex'));
            INSERT INTO kb_app_key(app_id,name,digest)
                 SELECT id,'extra',decode(repeat('dd',32),'hex') FROM knowledge_application;
            INSERT INTO knowledge_model(kind,provider,name,endpoint,secret,timeout_seconds,concurrency)
                 VALUES('EMBEDDING','ollama','test','http://localhost:55555','fake-secret-key',2,1);
            INSERT INTO knowledge_file(id,owner_account_id,file_name,format,size_bytes,sha256)
                 VALUES('{file}','{owner}','local.txt','TXT',{len(raw)},'{digest(raw)}');
            INSERT INTO knowledge_file_version(file_id,version,file_name,size_bytes,object_id,sha256,storage_bucket,legacy_knowledge_base_id)
                 VALUES('{file}',1,'history.txt',{len(prev)},'{history}','{digest(prev)}','{bucket}','{legacy}');
            INSERT INTO kb_trash(id,owner_id,kind,target_id,name,expires_at)
                 VALUES('{trash_id}','{owner}','FILE','{trash}','deleted.txt',now()+interval '1 day');
            INSERT INTO kb_trash_record(entry_id,relation_name,body)
                 VALUES('{trash_id}','knowledge_file',jsonb_build_object('id','{trash}','storage_bucket','{bucket}','size_bytes',{len(deleted)},'sha256','{digest(deleted)}'))
        """)
        print("正在创建隔离 RustFS 容器",flush=True)
        s3=k.run(['docker','run','--rm','-d','--pull','never','--name','jarvis-backup-s3-'+uuid.uuid4().hex,'-p','127.0.0.1::9000','-e','RUSTFS_ACCESS_KEY','-e','RUSTFS_SECRET_KEY','rustfs/rustfs:1.0.4','/data']).decode('ascii').strip()
        assert k.SHA.fullmatch(s3)
        try:
            endpoint='http://'+k.run(['docker','port',s3,'9000/tcp']).decode().strip()
            assert endpoint.startswith('http://127.0.0.1:')
            os.environ.update(KB_BACKUP_S3_BUCKETS=bucket,AWS_ACCESS_KEY_ID=os.environ['RUSTFS_ACCESS_KEY'],AWS_SECRET_ACCESS_KEY=os.environ['RUSTFS_SECRET_KEY'],KB_BACKUP_S3_ENDPOINT=endpoint,AWS_EC2_METADATA_DISABLED='true')
            client=boto3.client('s3',endpoint_url=endpoint,region_name='us-east-1',config=Config(signature_version='s3v4',s3={'addressing_style':'path'},connect_timeout=1,read_timeout=2,retries={'max_attempts':1}))
            for _ in range(45):
                try:
                    client.list_buckets()
                    break
                except Exception as err:
                    last=type(err).__name__
                    time.sleep(1)
            else: raise RuntimeError('RustFS '+last)
            client.create_bucket(Bucket=bucket)
            client.put_object(Bucket=bucket,Key=f'knowledge-documents/{legacy}/{history}',Body=prev)
            client.put_object(Bucket=bucket,Key=f'knowledge-files/{owner}/{trash}',Body=deleted)
            print("正在验证定时备份与恢复",flush=True)
            subprocess.run([sys.executable, '-B','scripts/backup/knowledge.py','schedule',str(tmp/'archive'),'--cycles','1','--drill'],timeout=160,check=True)
            backup=next((tmp/'archive').iterdir())
            data=k.verify(backup)
            assert len(data['objects'])==3
            assert all(b'fake-secret' not in p.read_bytes() for p in backup.glob('*.copy'))
            try: k.backup(backup)
            except FileExistsError: pass
            else: raise AssertionError('allow overwrite')
            (backup/'objects'/'files'/owner/file).write_bytes(b'invalid')
            try: k.verify(backup)
            except ValueError: pass
            else: raise AssertionError('invalid checksum accepted')
            private = tmp / 'private'
            k.backup(private, private=True)
            manifest = k.verify(private)
            with k.isolated_postgres('pgvector/pgvector:pg18',False) as recovered:
                k.check_objects(recovered.restore(private, manifest), private / 'objects', manifest)
                assert recovered.sql("SELECT count(*) FROM sys_permission WHERE code='kb:storage'") == '1'
                assert recovered.sql("SELECT count(*) FROM kb_app_key") == '1'
                assert recovered.sql("SELECT secret FROM knowledge_model") == 'fake-secret-key'
                assert recovered.sql("SELECT count(*) FROM knowledge_image_signature") == '0'
            print('演练自测通过，覆盖脱敏与私有灾备、pgvector、RustFS 历史原件、回收站、本地文件、校验失败及覆盖保护。',flush=True)
        finally:
            k.run(['docker','stop','--time','5',s3])



if __name__ == '__main__':
    main()
