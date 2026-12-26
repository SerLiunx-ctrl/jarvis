# 知识库备份与恢复演练

[knowledge.py](../scripts/backup/knowledge.py) 从独立知识库 PostgreSQL 的 `public` 模式导出一致性快照，同时保存当前原件、文件历史版本和回收站原件。备份按数据库中的对象定位去重，兼容本地、RustFS 和旧版对象路径。已发布的向量、切片、版本快照、图像特征、授权关系及 Flyway 迁移历史随业务表保存。不会扫描或导出整个存储桶。

## 存储边界

- 默认模式清除账号密码哈希、应用主密钥摘要和模型密钥，停用应用及模型，跳过 `kb_app_key`、`collaboration_link`、`collaboration_ticket` 的行。恢复后必须重置账号密码、重发访问密钥及分享链接，重新配置并启用模型与应用。
- 对于需要保留上述数据的私有灾备，在 `backup` 或 `schedule` 后显式添加 `--private`。此模式保留全部业务表数据，**包含模型密钥、密码哈希、分享授权及应用密钥摘要**。仅在严格隔离、限制访问且加密的文件系统上启用，同时保护临时文件目录。脚本自身不加密。两种模式的原件、切片、历史内容及用户输入中都可能包含敏感信息。
- 数据库角色、集群设置、其他模式、Redis 会话与缓存、部署配置及外部连接凭据均不在备份内。需要独立保管部署配置与服务端密钥。备份目标应位于私有存储，避开源码、原件根目录和 Web 静态目录。不要把其他业务表放在本库 `public` 下。
- 数据库事务导出的快照用于转储、对象定位及计数，随后读取原件。备份期间建议暂停永久清理、历史版本淘汰和表结构迁移。缺失原件、未声明的桶、长度或已登记摘要不符会让备份失败。失败目录不会被重用。校验清单使用 SHA-256，仅用于检测损坏。只恢复来源可信并受访问控制的备份。

## 连接准备

使用 Python 3.11 或更高版本。在项目根目录执行，数据库可用同主版本的 `psql`、`pg_dump` 从宿主机连接，也可在指定的数据库容器内执行。读取账号需要访问所有业务表及序列。建议配置只读账号并从密钥管理服务注入连接凭据。脚本不读取项目的开发配置。

| 环境变量 | 用途 |
| --- | --- |
| `KB_BACKUP_DB`、`KB_BACKUP_DB_USER` | 必填，分别为独立数据库名与读取账号 |
| `PGHOST`、`PGPORT`、`PGPASSFILE` | 宿主机直连时使用 PostgreSQL 客户端连接参数 |
| `KB_BACKUP_PG_CONTAINER` | 选填，指定本机 PostgreSQL 容器，在容器内通过本地套接字执行数据库命令。需要时可注入 `PGPASSWORD` |
| `KB_BACKUP_FILE_ROOT` | 存在本地原件时设置为 `jarvis.knowledge.document-storage-path` 对应的绝对路径，需要可读 |
| `KB_BACKUP_S3_ENDPOINT`、`KB_BACKUP_S3_BUCKETS` | 存在 S3 原件时必填，分别为 RustFS 等服务的完整地址和允许读取的桶名，多个桶用英文逗号分隔且不加空格 |
| `AWS_ACCESS_KEY_ID`、`AWS_SECRET_ACCESS_KEY` | 存在 S3 原件时需要，使用只读凭据。临时凭据可同时指定 `AWS_SESSION_TOKEN` |
| `AWS_DEFAULT_REGION` | 默认 `us-east-1`，S3 使用路径式寻址 |

仅使用本地原件时无需额外 Python 包。读取 S3 需要在隔离虚拟环境中安装 `boto3`。恢复演练需要 Docker 和本机已准备好的 pgvector 镜像，默认 `pgvector/pgvector:pg18`，用 `--image` 选择与源数据库同主版本并支持相应 pgvector 类型和索引的可信镜像。镜像缺失时会失败，不会自动下载。

## 备份和定时运行

先配置上一节的连接参数。以下为 PowerShell 示例，目标为此前不存在的新目录。

```powershell
python scripts/backup/knowledge.py backup D:\vault\kb-001
python scripts/backup/knowledge.py verify D:\vault\kb-001
python scripts/backup/knowledge.py drill D:\vault\kb-001
```

定时模式在指定父目录下按 UTC 时间和随机后缀新建子目录。第一轮立即运行。可用 `--cycles 1` 运行一轮后退出，以便接入已有的任务调度器。默认持续运行，按上一轮开始时间计算间隔，单进程内不会重叠。持续运行时失败信息写入标准错误，下个周期继续。有限次数模式遇到失败会返回非零退出码。脚本不注册系统服务，不自动删除历史备份。

```powershell
python scripts/backup/knowledge.py schedule D:\vault\scheduled --every-hours 24 --drill --cycles 1
python scripts/backup/knowledge.py schedule D:\vault\scheduled --every-hours 24 --drill
```

## 恢复演练

`drill` 在校验转储及原件清单后新建独立容器，禁用网络和数据库 TCP 监听，无宿主机目录挂载。不会连接源库、覆盖已有数据库或改写原始 S3 桶。原件恢复到新的本地目录，演练库内当前文件、历史文件与回收站对象定位转换为本地路径。恢复结束时核对各表行数、对象长度与摘要，执行 pgvector 余弦距离查询，并在默认模式下检查脱敏状态。

默认退出时停止并移除本次新建的容器和临时原件目录。需要留存副本时使用 `--keep-at` 指定一个**不存在的**目录，命令成功后显示随机容器名。

```powershell
python scripts/backup/knowledge.py drill D:\vault\kb-001 --keep-at D:\vault\drill-001
```

可在 Docker 容器中通过 `psql` 核对该副本。检查完毕后用 `docker stop` 指定本次打印的完整容器名，容器及临时数据库卷自动删除。留存的本地原件目录由操作者管理。恢复不自动启动业务服务，也不会切换线上数据库。正式灾备切换前应独立核对版本、账号与服务授权、外部来源、Webhook 和未完成任务，避免恢复副本重复发送回调或触发同步。

## 隔离自测

在已准备好 `pgvector/pgvector:pg18`、`rustfs/rustfs:1.0.4` 及 `boto3` 的本机，用以下命令执行。脚本仅向新建的临时实例写入合成记录，所有 PostgreSQL 容器禁用网络，RustFS 使用随机凭据和仅绑定回环的临时端口。测试结束自动清理。

```powershell
python -B scripts/backup/selftest.py
```

覆盖当前 Flyway 迁移 SQL、定时单轮、默认脱敏及私有灾备、图像特征表和存储核查权限、S3 历史路径、回收站、本地原件、损坏检测与禁止覆盖。自测不会注册系统计划任务。
