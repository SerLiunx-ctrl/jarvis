# 知识库工作区

## 从原件到检索

1. 在“所有文档”上传账号原件，在“归类与版本”里填写文件夹和标签。文件夹是逻辑路径，例如 `产品/部署`。多个标签可用中英文逗号分隔。
2. 新建知识库时选择已有文件，或在详情里批量引用。也可以在详情直接上传文件。在“开始上传”之前点击“预览切片”，多文件队列可以逐个选择。预览只解析本次输入，不创建文件、索引或向量。
3. 右上角“任务中心”可查看索引进度、整库重建和本次会话上传。索引及整库任务由服务端维护，打开面板后每 30 秒刷新。上传列表只保存在当前页面的内存中，刷新页面后以服务端文件和索引状态为准。
4. 点击文档名检查失败原因和切片。使用“游乐场”试查，再从“检索评测”保存预期来源并验证命中情况。参见[检索策略与评测](retrieval.md)。
5. “概览”显示账号全量统计，单库详情统计库内全部引用，均与当前列表筛选和分页无关。一个原件被两个库引用时，在账号原文件容量中计一次，在各库引用容量中分别计一次。已发布的切片数包含被禁用的切片。“数据看板”的增长图统计当前仍保留的文件和切片，重建可能改变切片创建日期。

## 文件管理

- 服务端为新上传的原件计算 SHA-256。浏览器使用 Web Crypto 对不超过 64 MiB 的文件做上传前检查，需本机安全上下文或 HTTPS。没有摘要的历史文件不能用于摘要匹配。查重限定在当前账号内。所有文档页可关闭重复检查，库内上传可选择复用原件。
- 同格式替换会保存当前版本，引用该原件的每个库都重新排队。恢复旧内容会创建一个更高版本号，原件标识不变。文件名可另行重命名。替换后至新索引发布前，检索仍可能返回上一次发布的内容，检索结果中的原文预览按命中索引的来源版本打开。待审版本、归档与回收的行为详见[文档发布与运维](publication-and-operations.md)。
- 若任何引用有人工维护切片，文件替换和回滚会返回冲突。确认可以放弃人工修改后，在相关知识库的“切片管理”中执行“恢复自动切分”。
- 移除引用和删除知识库只清理相应索引。删除原件会删除它的历史版本。批量删除只面向未引用文件，提交时服务端重新检查，任何文件不可删除时整批回滚。

## 切片维护和模型迁移

切片管理支持按文档、正文筛选，新增、编辑、禁用、启用、删除、合并下一片和重新向量化。仅合并位置与启用状态一致的相邻切片。编辑会重新生成向量，禁用项退出检索和相邻上下文。提交时携带读取的 `revision`，遇到 HTTP 409 时请刷新并核对最新内容。对于人工维护文档，普通重建和换模型都保留人工正文、切片标识与禁用状态。

从 `nomic-embed-text` 迁移到 `bge-m3` 的步骤如下。

1. 确认服务端 Ollama 已有 `bge-m3`，等待目标库当前索引任务结束。从知识库详情打开“整库重建”。
2. 选择 Ollama，模型填 `bge-m3`，维度填 `1024`。默认保留每份文档原有的切片长度和重叠长度。勾选“使用以上参数重新切分已有文档”只影响自动切分的文档。
3. 提交后在任务中心查看完成的文档数。构建临时向量需要额外的数据库空间。整库发布前核对库设置、全部文档及各自版本，若快照已变化或构建失败，丢弃本轮临时结果，修正原因后可重新提交。
4. 发布后核对库详情的模型、文档数和切片数，再运行原有评测。自动切分文档的切片标识可能变化，请复核具体切片级的标注。

## 平台接口

以下路径相对 `/api`，使用平台账号 Bearer 认证。列表用 `page` 和 `size` 分页。开放应用使用[开放平台接口](open-platform.md)，不直接调用账号原件管理接口。

| 方法和路径 | 输入与用途 |
| --- | --- |
| `GET /files` | 按名称、引用状态、格式、`tag`、`folder`、`sha256` 筛选 |
| `PUT /files/organize` | `fileId`、`folder`、`tags` |
| `POST /files/replace` | multipart 上传 `fileId`、`file` |
| `GET /files/versions`、`POST /files/restore` | 用 `fileId` 查询历史，恢复时另传 `version` |
| `DELETE /files/batch` | 查询参数 `fileIds`，多个标识以逗号分隔，最多 100 个 |
| `POST /knowledge-bases/documents/batch` | `knowledgeBaseId`、`action`、`ids`。`LINK` 使用原件标识，`UNLINK`、`REINDEX`、`RETRY` 使用文档引用标识，同一请求全部成功或全部回滚 |
| `POST /knowledge-bases/documents/preview` | multipart 上传 `knowledgeBaseId`、`file`、可选切片参数和分页参数 |
| `GET /knowledge-bases/documents/chunks/manage` | `knowledgeBaseId`、`documentId`、可选 `term`，返回 `revision` 和包含禁用项的切片页 |
| `POST /knowledge-bases/documents/chunks/manage` | 库和文档标识、`revision`、`action` 及操作字段。支持 `ADD`、`EDIT`、`MERGE`、`ENABLE`、`DISABLE`、`DELETE`、`EMBED`、`RESET` |
| `POST /knowledge-bases/rebuild` | `knowledgeBaseId`、目标模型参数和可选 `resetChunking`，HTTP 202 表示已受理 |
| `GET /knowledge-bases/rebuild` | 可选 `knowledgeBaseId`，按时间倒序分页 |
| `GET /workspace/overview`、`GET /workspace/library` | 账号全量概览、按 `knowledgeBaseId` 汇总单库容量及切片 |
| `GET /workspace/tasks`、`GET /workspace/charts` | 分页查询任务，按 `days` 读取统计图表 |

## 隔离测试

Maven HTTP 测试通过 `JARVIS_TEST_DB_URL`、`JARVIS_TEST_DB_USER`、`JARVIS_TEST_DB_PASSWORD`、`JARVIS_TEST_REDIS_URL` 指向独立测试实例。启用容器 OCR 测试时另设 `JARVIS_TEST_OCR_IMAGE`，见 [OCR 说明](../knowledge-base/ocr/README.md)。

另有一份[真实模型验收脚本](../scripts/verify_workspace.py)。仅用于隔离的本机服务，默认 `127.0.0.1:48081`，可通过 `JARVIS_QA_PORT` 修改端口。需要 Python 3、`requests`、开启后台索引、默认模型 `nomic-embed-text` 768 维以及本机 `bge-m3` 1024 维。运行 `python -X utf8 scripts/verify_workspace.py`。脚本会注册随机测试账号，并故意提交一次错误维度来验证失败保护。正常完成会删除本次创建的库与原件，账号和统计记录保留在隔离库。
