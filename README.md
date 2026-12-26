# Jarvis

Jarvis 是一个可自托管的**个人 AI 助手**项目。我们的愿景是让 AI 在线完成一切工作。

**目前仅知识库模块可用**。后续计划加入多轮对话、工具调用和独立沙盒，让你能用自然语言交代任务，由 Jarvis 查找资料、执行操作并交付结果。

[项目规划](#项目规划) · [知识库功能](#知识库功能) · [本地运行](#本地运行) · [第一次检索](#第一次检索) · [接口接入](#接口接入) · [配置说明](#配置说明) · [项目结构](#项目结构) · [许可证](#许可证)

## 项目规划

| 能力 | 状态 | 用途 |
| --- | --- | --- |
| 知识库 | 已可用 | 管理个人资料，跨库检索原文并追溯出处 |
| 多轮对话 | 规划中 | 结合上下文理解需求，在对话中确认细节、调整任务 |
| 工具调用 | 规划中 | 连接外部服务，在授权范围内获取数据、执行操作 |
| 独立沙盒 | 规划中 | 在隔离环境中运行代码、处理文件并生成结果 |

### 未来的使用场景

> 帮我找出上季度退货率最高的三款商品，整理成一份带图表的报告。

Jarvis 会先和你确认退货率的统计口径，从知识库查找退货规则，调用工具获取订单和退货数据，再在独立沙盒中计算退货率、绘制图表并生成报告。

## 知识库功能

上传文档后，后台按知识库配置完成解析、切片和向量化。你可以在「游乐场」跨库检索，也可以通过开放接口把命中的原文和出处接入自己的应用。

- **多个知识库可以复用同一份文件**，分别选择向量模型和切片参数。移除引用只清理对应索引，仍有引用的原文件无法删除。
- **异步索引支持重试和重建**。文档详情每 30 秒刷新一次任务阶段和已向量化的切片数，任务结束后停止刷新。重建期间仍可检索上一次发布的兼容索引。
- **混合检索**通过 LangChain4j 组合标题、正文关键词和 pgvector 向量召回，融合排名后重排、去重。关键词支持中文双字匹配，也能识别 `vfio-pci`、`i915` 等技术词。
- **索引维护**支持上传前预览切片、批量重建、手动增删和合并切片。整库换模型时，服务在后台构建新索引，通过版本检查后统一发布。任务中心汇总上传、文档索引和整库重建进度。
- **检索评测**可保存问题和预期来源，对比不同模型、知识库与检索策略的 Hit@K、Recall@K、MRR 和耗时。游乐场提供通道排名、得分、高亮、上下文和原文定位。知识图谱支持按共现词回查证据。
- **文件管理**支持目录、标签、重复内容识别、原件替换和历史版本恢复。数据源可按计划从网页、Git 分支归档、S3、WebDAV 导入资料。
- **应用授权**按库分配检索、读取文档、上传、删除引用和管理权限，支持密钥到期、调用额度、访问记录和事件订阅。可通过 REST、只读 MCP 工具或 SDK 访问授权内容。
- **数据看板**支持按时间、知识库和请求来源查看命中率、P50 / P95 耗时、缓存使用率和召回成功率，也可查看容量分布、增长趋势、热门库、应用调用、未命中问题和失败原因。

| 文件格式 | 解析方式与原文定位 |
| --- | --- |
| TXT、Markdown | 读取 UTF-8 文本，Markdown 保留标题路径 |
| DOC、DOCX | 使用 Apache POI 提取未加密 Word 的正文、表格和可识别的标题 |
| XLS、XLSX | 按工作表和连续数据行切片，保留工作表名及单元格范围，公式读取已保存的计算结果 |
| PDF | 使用 Apache PDFBox 逐页提取文本并保留页码。可选 OCR 识别无文本页 |
| PNG、JPEG | 可用 OCR 或图像描述检索文字，也可用样图按颜色、构图找相似图片 |
| PPT、PPTX | 读取标题、正文、表格和可选备注，保留幻灯片页码 |
| CSV、JSON、XML | 按列或层级字段提取，支持指定目标字段 |
| HTML、HTM | 离线提取标题和正文 |

### 新增能力

| 入口 | 可以完成的工作 |
| --- | --- |
| 知识库 → 文档管理 | 给库内引用设置自定义属性和有效期，编辑 TXT 或 Markdown 原件。更改原件会影响引用它的所有知识库 |
| 知识库 → 表格查询、知识图谱、健康度 | 按列分析 Excel、对比工作表、按关系追溯证据、核查重复与潜在冲突 |
| 知识库 → 版本、权限 | 创建快照、查看差异、回滚或迁移，按人员、组织或文档设置访问范围 |
| 共享与协作、知识广场 | 创建组织、部门及分组，申请访问、审批、收藏、订阅或分享指定内容 |
| 模型管理、检索配置 | 管理连接，选择改写、重排、OCR、图像与向量模型，配置增量索引、语义切分和父子切片 |
| 游乐场 | 比较两组知识库和检索策略，查看命中切片、原文出处和各阶段耗时 |
| 任务中心、通知中心 | 筛选任务、暂停、继续、取消、重试，检查同步失败和用量预警 |
| 接口文档 → 在线调试 | 填入应用凭据后发送真实请求，生成多语言调用示例 |

### 功能指南

- [解析流水线、敏感检查、批量导入与模板](docs/processing.md)
- [文档审核、回收站、工作页和资源监控](docs/publication-and-operations.md)
- [离线备份、定时计划与隔离恢复](docs/backup.md)
- [版本、迁移、在线编辑和任务中心](docs/knowledge-workflows.md)
- [模型中心和智能处理](docs/models.md)
- [表格、图谱与知识健康度](docs/insights.md)
- [组织协作、广场与分享](docs/collaboration.md)
- [账号权限和配额](docs/access-control.md)

- [工作区、批量操作与整库迁移](docs/workspace.md)
- [检索策略、调试、评测与图谱](docs/retrieval.md)
- [数据源配置、原文预览与 Excel 结构化查询](knowledge-base/SOURCES.md)
- [OCR 部署与限制](knowledge-base/ocr/README.md)
- [开放平台、SDK、MCP 与 Webhook](docs/open-platform.md)

本地默认关闭 OCR 与 Webhook 投递，远端数据源需要管理员配置允许的主机或连接。已部署的实例升级前请备份 PostgreSQL 和原件。Flyway 在启动时执行迁移。对已运行 V28 至 V30 的实例，V31 会清除试验性的助手任务、结果、反馈及其专属授权，释放对应的待处理任务额度。已有知识库、文档、索引和其他应用授权保留。

## 本地运行

以下步骤用于在本机运行知识库服务和前端。请准备 JDK 25、Maven 3.9、Node.js 22.12 或更高版本、npm 和 Ollama。在项目根目录打开 PowerShell，运行 `mvn -version` 确认 Maven 使用 JDK 25。

### 1. 准备 PostgreSQL、Redis 和模型

如果已有支持 pgvector 的 PostgreSQL 和 Redis，可以跳过 Docker 命令，在下一步填写自己的连接信息。新环境可用下面的命令启动两个仅监听本机的开发容器，示例密码仅供本地测试。

```powershell
docker run -d --name jarvis-pg -p 127.0.0.1:15432:5432 -e POSTGRES_DB=jarvis -e POSTGRES_USER=jarvis -e POSTGRES_PASSWORD=jarvis_dev pgvector/pgvector:pg18
docker run -d --name jarvis-redis -p 127.0.0.1:16379:6379 redis:7-alpine
```

确保 Ollama 服务已启动，默认地址为 `http://127.0.0.1:11434`。在该服务上拉取默认的 768 维向量模型。

```powershell
ollama pull nomic-embed-text
```

### 2. 启动知识库后端

目标数据库 `jarvis` 需要提前创建。首次启动时 Flyway 执行[数据库迁移](knowledge-base/src/main/resources/db/migration)，包括在 `public` 下启用 `vector` 扩展。若迁移账号没有创建扩展的权限，请先由数据库管理员在目标库执行 `CREATE EXTENSION IF NOT EXISTS vector WITH SCHEMA public;`。

```powershell
$env:JARVIS_KB_DB_URL = 'jdbc:postgresql://127.0.0.1:15432/jarvis'
$env:JARVIS_KB_DB_USER = 'jarvis'
$env:JARVIS_KB_DB_PASSWORD = 'jarvis_dev'
$env:JARVIS_KB_REDIS_URL = 'redis://127.0.0.1:16379'

mvn -pl knowledge-base -am package -DskipTests
java -jar knowledge-base/target/knowledge-base-1.0.0.jar --jarvis.s3.enabled=false --jarvis.knowledge.document-storage-bucket=
```

知识库服务默认启用 S3。上面的启动命令同时关闭 S3 客户端并清空桶名，新上传的文件保存在 `./data/knowledge-documents`。后端启动后可访问 [Swagger UI](http://127.0.0.1:38080/swagger-ui/index.html)。

### 3. 启动知识库前端

在项目根目录另开一个终端。

```powershell
Set-Location frontend-kb
npm ci
npm run dev
```

打开[知识库首页](http://127.0.0.1:5173/)或无需登录的[开放接口文档](http://127.0.0.1:5173/docs)。Vite 默认将 API 请求转发至 `http://127.0.0.1:38080`。如需更换后端地址，可在 `frontend-kb/.env.local` 中设置 `KB_PROXY_TARGET`，然后重启开发服务。

## 首次配置管理员

先注册并登录管理账号，在个人中心或 `GET /api/auth/me` 返回的 `data.id` 中确认账号 UUID。设置 `JARVIS_ADMIN_BOOTSTRAP_ACCOUNT_ID`，用同一个数据库重启后端。登录后左侧会出现「系统管理」。初始化只生效一次，成功后可移除该环境变量。系统没有默认管理员，也不会提升第一个注册账号。

升级时已有账号沿用原业务权限和不限额度模板，旧版会话需重新登录。新用户默认具备平台功能，开放接口需单独开通。管理员可分配角色、开放接口和额度，查看占用及操作记录。具体配置和验收示例见[权限与配额](docs/access-control.md)。

## 第一次检索

1. [注册账号](http://127.0.0.1:5173/register)并登录，在「所有文档」上传本项目的 `README.md`。
2. 打开「知识库」，新建一个知识库，使用默认模型并选中刚上传的文件。
3. 进入知识库详情，等待文档从「待索引」进入「索引中」，最终显示「已就绪」（`READY`）。若状态为「失败」（`FAILED`），打开文档详情查看原因，修复后重试。
4. 在「游乐场」勾选该库，输入「如何使用本地文件存储？」。点击「查看来源」核对命中切片与原文。

## 接口接入

知识库服务默认地址为 `http://127.0.0.1:38080`。Apifox 可分别导入下表中的 OpenAPI 定义。

| 调用方 | 认证方式 | 检索接口 | OpenAPI |
| --- | --- | --- | --- |
| 平台账号 | `Authorization: Bearer <token>` | `POST /api/knowledge-bases/search` | [平台接口](http://127.0.0.1:38080/v3/api-docs/platform) |
| 外部应用 | 同时传入 `X-App-Id` 和 `X-App-Key` | `POST /api/open/v1/knowledge-bases/search` | [开放接口](http://127.0.0.1:38080/v3/api-docs/open-api) |

平台通过 `POST /api/auth/login` 登录，读取 `data.accessToken` 作为 Bearer 令牌。`POST /api/auth/logout` 撤销当前 Redis 会话。

外部应用需先在「应用管理」中创建并绑定知识库，确保应用已启用、知识库已对应用开放。AppKey 仅在创建和轮换成功时显示，请保存在调用方服务端。将示例中的两个请求头和知识库 ID 替换为实际值即可测试。

```http
POST /api/open/v1/knowledge-bases/search HTTP/1.1
Host: 127.0.0.1:38080
Content-Type: application/json
X-App-Id: <AppId>
X-App-Key: <AppKey>

{
  "knowledgeBaseIds": ["281f26d9-979f-4352-a723-3d95f53f3515"],
  "question": "如何使用本地文件存储？",
  "topK": 5
}
```

- `knowledgeBaseIds` 可传多个库的 UUID，调用方必须能访问全部指定的库。`topK` 控制合并后的返回条数，范围为 1 至 20，默认 5。
- JSON 响应包含 `code`、`message`、`data`。业务成功码统一为 `200`，HTTP 状态码单独判断。检索结果在 `data.records` 中，无命中时返回空数组。
- 每条记录包含 `content`、`fileName`、`knowledgeBaseName` 等字段。PDF 可通过 `pageNumber` 定位，Excel 可通过 `sheetName` 和 `cellRange` 定位。结果按综合相关性 `score` 排序，`similarity` 表示向量余弦相似度，纯关键词模式下为 0。

## 配置说明

完整配置见 [application.yml](knowledge-base/src/main/resources/application.yml)。建议通过环境变量传入部署参数和密钥。

| 配置项 | 默认值或用途 |
| --- | --- |
| `JARVIS_KB_EMBEDDING_PROVIDER` | 默认 `ollama`，也支持 `openai-compatible` |
| `JARVIS_KB_EMBEDDING_BASE_URL`、`JARVIS_KB_EMBEDDING_API_KEY` | 默认供应商的服务地址和密钥 |
| `JARVIS_KB_EMBEDDING_MODEL`、`JARVIS_KB_EMBEDDING_DIMENSIONS` | 默认 `nomic-embed-text` 和 `768`，维度必须与模型输出一致 |
| `JARVIS_KB_DEFAULT_CHUNK_SIZE_CHARACTERS`、`JARVIS_KB_DEFAULT_CHUNK_OVERLAP_CHARACTERS` | 默认切片上限 1200、重叠 180，按 Unicode 码点计数 |
| `JARVIS_KB_MAX_FILE_SIZE`、`JARVIS_KB_MAX_UPLOAD_SIZE` | 默认单文件 200 MiB、单次请求 201 MiB，账号上限可更低 |
| `JARVIS_ADMIN_BOOTSTRAP_ACCOUNT_ID` | 首次初始化超级管理员的已有账号 UUID，默认留空 |
| `JARVIS_SEARCH_CONCURRENCY`、`JARVIS_INDEX_CONCURRENCY`、`JARVIS_MODEL_CONCURRENCY` | 集群并发上限，默认分别为 32、8、4 |
| `JARVIS_WORKLOAD_PREFIX` | Redis 并发计数命名空间，同一集群使用相同前缀 |
| `JARVIS_KB_SESSION_TTL` | 平台登录会话默认有效期 `1h` |
| `JARVIS_KB_SEARCH_CACHE_TTL` | 检索缓存默认有效期 `5m`，设为 `0s` 可关闭 |
| `JARVIS_KB_DOCUMENT_STORAGE_PATH` | 本地原文件目录，默认 `./data/knowledge-documents` |

### 模型与切片

全局配置为新知识库提供默认值。每个库保存自己的供应商、模型、维度和切片参数，上传文档时可单独覆盖切片长度及重叠长度。已有文档时，使用知识库详情中的「整库重建」迁移模型。例如本地已安装 `bge-m3` 时，选择 Ollama、`bge-m3` 和 1024 维。直接通过更新接口改变配置可能使旧索引与目标模型不兼容。单文档重建沿用该文档已保存的索引配置。

### 检索缓存

每次检索先校验权限。当账号、知识库范围、有效配置、问题和 `topK` 都相同时，系统在有效期内复用缓存结果。修改知识库、增删文档引用、重命名文件或发布新索引会使旧版本缓存失效。

### RustFS 和其他 S3 兼容存储

1. 创建存储桶，将桶名填入 `JARVIS_KB_DOCUMENT_STORAGE_BUCKET`。
2. 设置 `JARVIS_S3_ENABLED=true`，配置 `JARVIS_S3_ENDPOINT`、`JARVIS_S3_REGION`、`JARVIS_S3_ACCESS_KEY` 和 `JARVIS_S3_SECRET_KEY`。按服务要求设置 `JARVIS_S3_PATH_STYLE_ACCESS`。
3. 移除本地启动命令中的两个 `--jarvis.` 参数，重新启动后端。

切换存储只影响新文件。已有文件仍从原位置读取，请保留对原目录和存储桶的访问权限。

## 项目结构

| 目录 | 职责 |
| --- | --- |
| [knowledge-base](knowledge-base/) | Spring Boot 知识库服务、异步索引、检索和开放接口 |
| [frontend-kb](frontend-kb/) | React 19、TypeScript、Vite 构建的知识库前端和开发者文档 |
| [sdk](sdk/) | Java、Python、TypeScript 客户端，MCP 与 Webhook 示例 |
| [framework](framework/) | 通用响应、Spring Security 鉴权、权限、配额、MyBatis-Plus、Redis、模型调用和 S3 共用模块 |
| [agent](agent/) | 预留的 Agent 模块，目前仅有 Maven 模块定义 |

在根目录执行 `mvn -pl knowledge-base -am test` 运行后端测试。HTTP 集成测试需要独立的 PostgreSQL 和 Redis 测试实例，并配置 `JARVIS_TEST_DB_URL`、`JARVIS_TEST_DB_USER`、`JARVIS_TEST_DB_PASSWORD` 和 `JARVIS_TEST_REDIS_URL`。前端安装依赖后在 `frontend-kb` 中执行 `npm run build` 生成 `dist/`。开发约定见 [AGENTS.md](AGENTS.md)。

## 许可证

本项目采用 [MIT + NO CLAUDE（MITNC-1.0）](LICENSE)，标识为 `LicenseRef-MITNC-1.0`。该许可排除 Anthropic、其关联方及第 2 条定义的其他主体，属于源码可用许可，不符合 [OSI 开源定义第 5 条](https://opensource.org/osd)。

独立第三方可以为自身与 Anthropic 无关的目的选择工具，这不会授予 Anthropic 保留、训练或评估本项目内容的权利。再分发时须保留版权和许可声明，并遵守第 2 条的限制。完整条款见 [LICENSE](LICENSE)，版本来源见[上游存档](https://github.com/the-shop/mitnc/blob/main/versions/MITNC-1.0/LICENSE)。
