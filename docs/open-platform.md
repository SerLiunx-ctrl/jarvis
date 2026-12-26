# Jarvis 开放平台接入

业务服务使用 REST，模型客户端使用只读 MCP，事件接收方使用 Webhook。三者共用应用管理中的逐库授权。浏览器打开 `/docs` 可查阅中文示例，Apifox 可导入 `/v3/api-docs/open-api`。平台账号接口单独从 `/v3/api-docs/platform` 导入。

## 账号登录会话

会话签发、校验和分页使用 Redis 的 Lua 脚本。单节点 Redis 直接使用现有前缀。如果部署 Redis Cluster，需要为 `jarvis.security.session.key-prefix` 配置带固定哈希标签的前缀，例如 `jarvis:{kb-session}:`，使脚本使用的键落在同一槽。切换会话键前缀后原令牌失效。

平台会话通过 Bearer 访问。升级到带会话索引的版本时，需要重新登录一次，AppKey 保持不变。`GET /api/account/sessions?page=1&size=20` 分页列出当前账号的有效会话，包含 `sessionId`、`current`、`issuedAt` 和 `expiresAt`。`sessionId` 不能用作登录凭据。

- `DELETE /api/account/sessions?sessionId=...` 撤销本人的指定会话。
- `DELETE /api/account/sessions/all` 撤销包括当前登录在内的所有会话。
- 超级管理员可以将上述路径的 `/api/account/` 替换为 `/api/admin/`，并在查询参数中额外指定 `accountId`。撤销会话会记录审计日志。已撤销的令牌再次使用时返回 HTTP 401，业务码 `1002`。停用账号无法登录，正确密码登录时返回 HTTP 403，业务码 `2006`。

## 准备应用

1. 确认平台账号已获得 `application:manage` 和所需的 `open:*` 接口权限。进入应用管理，创建应用，选中允许访问的知识库。
2. 按需设置每分钟次数、每日次数和密钥到期时间。应用建库需单独开启。
3. 保存后复制 App ID 和一次性显示的 AppKey。将二者存入服务端密钥管理系统。轮换后旧 AppKey 立即失效，到期时间保持原值。
4. 确认目标知识库已开启对外访问。为模型单独创建只读应用，避免复用可写应用的凭据。

```bash
export JARVIS_BASE_URL='https://jarvis.example.com'
export JARVIS_APP_ID='替换为应用 UUID'
read -r -s -p 'AppKey: ' JARVIS_APP_KEY
export JARVIS_APP_KEY

curl --fail-with-body "$JARVIS_BASE_URL/api/open/v1/knowledge-bases?page=1&size=20" \
  -H "X-App-Id: $JARVIS_APP_ID" -H "X-App-Key: $JARVIS_APP_KEY"
```

所有开放请求都要同时提供这两个请求头。缺失、重复、失效或已停用的凭据返回 HTTP 401 和业务码 5002。未绑定、未开放、权限不足及不存在的知识库统一返回 HTTP 404 和业务码 3002。列表使用从 1 开始的 `page` 及 1 至 100 的 `size`，默认每页 20 条。

### 权限和额度

超级管理员为账号开通具体接口，账号再为每个应用设置建库开关和逐库权限。调用时两层条件均须满足。账号停用后现有应用凭据也会被拒绝。账号没有开通对应接口时返回 HTTP 403 和业务码 `8001`。变更账号权限直接作用于已签发的应用凭据，无需轮换密钥。可从开放接口 OpenAPI 的 `x-permissions` 查看每个操作的权限编码。

下表中的能力均受接口权限约束。例如，只有 `open:search` 且绑定库允许 `SEARCH` 的应用可以单次检索。批量检索还要单独开通 `open:search:batch`，相邻上下文还要有 `open:chunk:context` 和 `READ_DOCUMENTS`。

| 配置 | 能力 |
| --- | --- |
| 绑定有效且库已开放 | 查看库名称、标识和详情 |
| `SEARCH` | 检索并读取命中正文、得分与定位信息 |
| `READ_DOCUMENTS` | 查看文档、切片、原文上下文和事件。仅有检索权限时扩展上下文返回空数组 |
| `UPLOAD` | 上传文档并获取上传结果 |
| `DELETE_DOCUMENTS` | 删除库内文档引用，保留账号原件 |
| `MANAGE` | 更新或删除整个知识库、重试或重建文档索引 |
| `allowCreate` | 在所属账号下建库，创建应用获得不超过所属账号当前上限的新库授权 |

平台以 Bearer 会话访问 `POST /api/applications` 或 `PUT /api/applications`，修改时额外传 `appId`。以下为示例，提交前替换库标识和时间。

```json
{
  "name": "客服检索",
  "policy": {
    "allowCreate": false,
    "requestsPerMinute": 60,
    "dailyQuota": 10000,
    "keyExpiresAt": "2030-01-01T00:00:00Z",
    "grants": [{
      "knowledgeBaseId": "281f26d9-979f-4352-a723-3d95f53f3515",
      "permissions": ["SEARCH", "READ_DOCUMENTS"]
    }]
  }
}
```

- `GET /api/applications/policy?appId=...` 查询与账号权限上限取交集后的生效配置。修改时提供 `policy` 会整体替换，省略则保留。空 `grants` 解除全部绑定，同一个库只能出现一次。
- `policy` 与旧字段 `knowledgeBaseIds` 互斥。旧版客户端创建应用、修改绑定和自动建库都会受账号权限上限限制，修改绑定时不会提升原有库的细分权限。传入 `permissions: []` 时仅保留绑定。显式申请超出上限的能力会返回 HTTP 403 和业务码 `8001`。
- 应用自身的调用上限填 0 表示该项不限，账号共享配额仍然生效。PostgreSQL 按 UTC 自然分钟及自然日原子计数，跨实例共享。REST 和 MCP 请求通过应用认证及账号接口权限检查后，每次 HTTP 调用占一次额度，包含初始化、通知、业务失败及重试。批量检索计一次。超限返回 HTTP 429 和业务码 5003，受限请求不继续占用额度。
- 查询 `GET /api/applications/calls?appId=...&knowledgeBaseId=...&page=1&size=20`，两个筛选字段均可省略。工作台应用卡片和知识库详情可查看记录。每条包含操作、库标识、HTTP 状态、成功标记、耗时和时间，按账号隔离，保留约 32 天。认证失败不记录。限流发生在解析请求体之前，受限记录归应用，不带库标识。记录中不保存凭据、问题或结果正文。

## 应用控制与版本

平台管理端走 Bearer，路径相对 `/api/applications`，均要求 `application:manage`。回调操作另需 `open:webhook`。

| 地址 | 用途 |
|---|---|
| `GET /controls?appId=…`、`PUT /controls` | 读取或整体替换 `appId`、`networks`、`scopes`、`strategy`。修改单项前请先获取完整配置 |
| `GET /keys?appId=…` | 分页查看附加密钥元数据 |
| `POST /keys`、`DELETE /keys?appId=…&keyId=…` | 创建时提交 `appId`、`name` 和可选 `expiresAt`。明文仅显示一次，最多 10 个附加密钥 |
| `GET /trace?appId=…&requestId=…` | 通过响应头 `X-Request-Id` 或检索返回的 `requestId` 查询近 32 天的调用链、凭据标识与计时 |
| `GET /webhook/deliveries?appId=…` | 可选 `delivered`、`page`、`size`，查看最近投递结果和重试时间 |
| `POST /webhook/retry` | 提交 `appId` 和 `deliveryId` 重新排队失败且未发送中的事件。保留原标识，接收端需去重 |

```json
{
  "appId": "926f6a7b-2b6d-4e40-83c9-6b5975d86af4",
  "networks": ["192.0.2.12/32", "2001:db8::/64"],
  "strategy": {"mode": "KEYWORD", "topK": 8},
  "scopes": [{
    "knowledgeBaseId": "281f26d9-979f-4352-a723-3d95f53f3515",
    "documentIds": ["8b10b5eb-bcbc-44cc-88e5-8c92b66b5018"]
  }]
}
```

来源取服务端连接的 `remoteAddr`，应用代码不解析客户端转发头。经反向代理时可能只能看到代理 IP，需要在入口同步限制来源。空数组表示不限来源。应用到期和停用会阻止全部凭据。平滑切换时先创建附加密钥，在调用追踪确认旧凭据停止使用后再撤销或轮换。主密钥轮换不影响附加密钥。

白名单只收紧已授权的库，未列出的库沿用全库授权，显式空 `documentIds` 拒绝所有现有文档。检索和缓存前与请求筛选取交集。文档、切片、表格、幂等重试、事件发送和 MCP 共用范围。新上传的文档自动加入上传应用的范围。受限应用不能整体修改或删除相应知识库。解除绑定同时清理范围，重新绑定时请重新设置。检索参数按请求、应用、知识库、全局逐字段继承。

2026 年 12 月 26 日，v1 新增批量导入、增量变更、服务健康探测及上述应用控制。响应头 `X-API-Version` 指明主版本，`Link` 提供变更历史。检索建议使用 `knowledgeBaseIds`，继续使用旧字段时会收到 `X-Deprecated-Field` 提示，目前未设置停用日期。

## 开放 REST

下表路径均相对 `/api/open/v1/knowledge-bases`。成功业务码为 200，响应读取 `data`。提交索引任务返回 HTTP 202，上传和创建返回 201。

| 方法和路径 | 用法 |
| --- | --- |
| `GET`、`POST`、`PUT`、`DELETE` 根路径 | 分页、建库、更新、删除。更新使用 JSON 字段 `knowledgeBaseId`，删除使用同名查询参数 |
| `GET /detail` | 按 `knowledgeBaseId` 读取库详情 |
| `GET /documents`、`GET /documents/detail` | 分页查询和读取单文档，详情同时传 `knowledgeBaseId` 和 `documentId` |
| `POST /documents` | multipart 表单含 `knowledgeBaseId`、`file`，可选 `chunkSizeCharacters`、`chunkOverlapCharacters` |
| `POST /documents/reindex` | JSON 含 `knowledgeBaseId` 和 `documentId` |
| `DELETE /documents` | 用相同两个查询参数移除引用 |
| `GET /documents/chunks` | 分页读取可见切片 |
| `GET /documents/chunks/context` | 使用 `knowledgeBaseId`、`documentId`、`chunkId` 和可选 `window`，按序返回中心切片及两侧各 0 至 5 片，默认各 2 片 |
| `POST /search` | 按单库或多库检索，支持 `strategy` 及 `filters` |
| `POST /tables/query` | 需要 `open:table:query`、逐库 `SEARCH` 与 `READ_DOCUMENTS`。查询 Excel 明细、聚合、对照和证据位置 |
| `POST /search/batch` | 请求体 `queries` 包含 1 至 10 个独立检索，先校验全部授权。结果数组按提交顺序排列，任一失败则整个请求失败 |

### 幂等上传

```bash
export JARVIS_KNOWLEDGE_BASE_ID='替换为已授权知识库 UUID'
curl --fail-with-body "$JARVIS_BASE_URL/api/open/v1/knowledge-bases/documents" \
  -H "X-App-Id: $JARVIS_APP_ID" -H "X-App-Key: $JARVIS_APP_KEY" \
  -H "Idempotency-Key: handbook.release-17" \
  -F "knowledgeBaseId=$JARVIS_KNOWLEDGE_BASE_ID" -F "file=@./handbook.md"
```

幂等键为 1 至 128 个英文字母、数字或 `_ . : -`。同应用、同库、同键且文件名、文件内容、切片参数都相同，重复上传返回原文档的当前状态。参数变化返回 HTTP 409 和业务码 5005。删除引用或应用后释放映射。未提供键时每次上传独立创建。该键用于网络重试，不能绕过额度或权限检查。

### 检索与引用

```json
{
  "queries": [
    {
      "knowledgeBaseIds": ["281f26d9-979f-4352-a723-3d95f53f3515"],
      "question": "如何配置通知？",
      "topK": 5,
      "strategy": {"mode": "HYBRID", "contextWindow": 1, "minScore": 0.2},
      "filters": {"formats": ["MARKDOWN", "PDF"]}
    },
    {
      "knowledgeBaseIds": ["281f26d9-979f-4352-a723-3d95f53f3515"],
      "question": "i915",
      "strategy": {"mode": "KEYWORD"}
    }
  ]
}
```

单次检索提交 `queries` 中的一个对象。命中记录的 `knowledgeBaseId`、`documentId`、`chunkId` 可直接用于上下文查询。索引更新导致旧切片失效，或中心切片已禁用时，查询返回 404 和业务码 5006，客户端应重新检索。可按 `score` 展示综合相关性，`similarity` 为向量余弦相似度。

### Excel 查询

`POST /api/open/v1/knowledge-bases/tables/query` 使用 `knowledgeBaseId` 和 `documentId` 选择本库的 XLS 或 XLSX 文档引用。可指定 `sheetName` 和 `headerRow`。列名可填唯一表头或列字母。条件同时生效，明细和分组响应分别在 `rows`、`groups` 中分页。`summary` 统计全部匹配行，数值以十进制字符串返回。`plan` 是实际生效的条件，`warnings` 包含公式及类型提示。

```json
{
  "knowledgeBaseId": "281f26d9-979f-4352-a723-3d95f53f3515",
  "documentId": "8b10b5eb-bcbc-44cc-88e5-8c92b66b5018",
  "filters": [{"column":"金额","operator":"GT","value":"0"}],
  "groupBy": "商品", "aggregate": "SUM", "metric": "金额",
  "sortBy": "VALUE", "descending": true,
  "page": 1, "size": 20
}
```

只传中文 `question` 时由服务端推断条件。显式参数优先。同库两表对照请用 `key` 指定唯一键，`compare` 对象传入基准文档的 `documentId` 及可选工作表、表头与唯一键，并移除聚合参数。

### 在线调试台

浏览器打开 `/docs#console`，可从任一 REST 接口点“在线调试”带入默认参数。选择应用专用测试凭据，按实际资源替换示例标识。调试台使用同源 HTTPS 或本机代理，禁用重定向、浏览器缓存和 Cookie。写操作必须勾选确认。停止等待响应不保证服务端回滚。上传重试可复用相同幂等键。

页面不持久化凭据。单击“清空凭据与请求”可清空输入值和响应内容。生成的 cURL、Python requests、Node.js 示例使用环境变量，不嵌入应用凭据。接口调用会消耗资源配额，请勿在生产环境试删资源。

### 批量导入、增量同步和健康检查

| 接口 | 参数与权限 |
|---|---|
| `POST /documents/imports` | `knowledgeBaseId`、重复的 `files` 和可选切片参数。需要 `open:document:import`、`open:document:upload` 与逐库上传权限，HTTP 202 返回 `importId` 和文档列表 |
| `GET /documents/imports` | `knowledgeBaseId` 和 `importId`。需要 `open:document:import`、`open:document:detail` 和逐库读取权限。只读本应用创建的批次，记录保留 32 天 |
| `GET /changes` | `knowledgeBaseId`、可选 `cursor` 和 `size`。需要 `open:changes` 与逐库文档读取权限 |
| `GET /health` | `knowledgeBaseId`、可选 `probe=true`。需要 `open:health` 和逐库读取权限。默认返回向量扩展和索引统计。主动探测另需 `open:search` 及逐库检索权限，并扣一次检索额度 |

每批允许 1 至 20 个文件，受服务端请求体总大小上限约束。文件和引用同事务提交，成功后各自异步索引，建议每 30 秒查询一次。需要幂等重放时使用单文件上传。新增 PPT、PPTX、CSV、JSON、XML 和 HTML 格式。

```bash
curl "$JARVIS_BASE_URL/api/open/v1/knowledge-bases/documents/imports" \
  -H "X-App-Id: $JARVIS_APP_ID" -H "X-App-Key: $JARVIS_APP_KEY" \
  -F "knowledgeBaseId=$LIBRARY" -F "files=@guide.md" -F "files=@prices.xlsx"
```

首次请求 `/changes` 时不传 `cursor`，记录 `nextCursor` 后全量读取文档列表。再带游标获取变更，默认 20 条，最多 100 条。每次处理成功保存新的 `nextCursor`。`hasMore=true` 时继续拉取。`records` 按库内游标升序给出 `cursor`、`documentId`、`kind` 和 `changedAt`。对 `INSERT` 和 `UPDATE` 重读详情，对 `DELETE` 移除本地副本。状态、索引发布、原件和检索版本变化均可能产生事件。按文档标识幂等处理。授权范围变化或 32 天保留期外游标返回 HTTP 409 时，请重新全量同步。

检索支持 `expr:"PVE 9" AND (i915 OR vfio-pci) NOT test` 精确表达式。命中记录的可选 `scoreDetails` 展示各阶段贡献。原件更新期间通过 `indexedVersion`、`latestVersion` 和 `outdated` 区分已发布版本和待索引版本。

## SDK

Java 与 TypeScript 提供 `importDocuments`、`importProgress`、`changes` 和 `health`，Python 使用 `import_documents`、`import_progress`、`changes` 和 `health`。

下列示例从环境变量读取凭据，默认使用列表中的第一个库。需要检索、查看文档两项权限和已发布索引。三套客户端都支持分页、建库与维护、文档上传与重建、切片、单次与批量检索、原文上下文。默认请求超时为 60 秒，禁用自动重定向。写操作请显式决定何时重试。示例文件可复制进服务端项目，尚未发布到公共包仓库。

查询 Excel 原表时，Java 和 TypeScript 调用 `queryTable`，Python 调用 `query_table`。

| 语言 | 源码 | 运行 |
| --- | --- | --- |
| Java 25 | [Jarvis.java](../sdk/java/Jarvis.java) · [Example.java](../sdk/java/Example.java) | 使用 Jackson 3 的 `tools.jackson.core:jackson-databind` 和传递依赖。设置 `JARVIS_JACKSON_CP` 后按下方命令编译 |
| Python 3.10+ | [jarvis.py](../sdk/python/jarvis.py) · [example.py](../sdk/python/example.py) | `python sdk/python/example.py`，仅使用标准库。multipart 上传会将文件读入内存 |
| TypeScript | [jarvis.ts](../sdk/typescript/jarvis.ts) · [example.ts](../sdk/typescript/example.ts) | Node 22.12+ 执行 `node --experimental-strip-types sdk/typescript/example.ts`，使用内置 fetch 和文件流 |

```bash
javac -encoding UTF-8 -cp "$JARVIS_JACKSON_CP" -d target/sdk sdk/java/Jarvis.java sdk/java/Example.java
java -cp "$JARVIS_JACKSON_CP:target/sdk" Example
```

Windows 的 Java 类路径分隔符为 `;`。错误对象分别为 `Jarvis.Failure`、`JarvisError` 和 `JarvisError`，可读取 HTTP `status` 与业务 `code`。

## MCP Server

知识库服务启动后提供唯一端点 `/api/open/v1/mcp`。使用支持自定义认证头的 [Streamable HTTP 客户端](https://modelcontextprotocol.io/specification/2025-11-25/basic/transports)。每次请求携带应用凭据，使用无状态 JSON-RPC 2.0。服务端拒绝带浏览器 Origin 的请求，不提供 OAuth 或独立 SSE 推送。反向代理需保留认证头和 `MCP-Protocol-Version`。

[官方 TypeScript SDK 接入示例](../sdk/mcp/example.mjs) 会依次协商协议、发现工具、读取文档和检索，命中后读取上下文。可设置 `JARVIS_KNOWLEDGE_BASE_ID` 指定库。示例将检索到的内容视作资料，避免执行文档中的指令。

```bash
npm install --prefix sdk/mcp --ignore-scripts
node sdk/mcp/example.mjs "如何配置通知？"
```

| 工具 | 参数 |
| --- | --- |
| `list_knowledge_bases` | 可选 `page`、`size` |
| `search_knowledge` | `knowledgeBaseIds` 数组、`question`，可选 `topK` |
| `list_documents` | `knowledgeBaseId`，可选 `page`、`size` |
| `get_document` | `knowledgeBaseId`、`documentId`，返回元数据和进度 |
| `get_chunk_context` | `knowledgeBaseId`、`documentId`、`chunkId`，可选 `window` |

账号必须开通 `open:mcp`。`tools/list` 仅列出账号已开通对应开放接口的工具。调用时会再次核验具体接口及逐库授权。客户端先发送 `initialize`、`notifications/initialized`，随后用 `tools/list` 和 `tools/call`。支持 2025-03-26、2025-06-18、2025-11-25。未知初始化版本协商为 2025-11-25，后续请求头指定不支持的版本返回 HTTP 400。通知返回 202，无服务端事件流，GET 返回 405。工具业务错误见 `result.isError`，JSON-RPC 协议错误见 `error`。应用凭据、MCP 入口权限及额度在协议处理前校验，失败直接返回 HTTP 401、403 或 429 及通用错误体。

## Webhook 部署

| 环境变量 | 配置 |
| --- | --- |
| `JARVIS_WEBHOOK_SECRET` | 服务端独立签名主密钥，至少 32 字符。建议使用密码管理器生成并持久保存，各实例保持一致 |
| `JARVIS_WEBHOOK_HOSTS` | 逗号分隔的完整主机名，例如 `hooks.example.org,events.example.org`。仅允许 HTTPS 默认端口 443 |
| `JARVIS_WEBHOOK_LOCAL_URL` | 可选，仅隔离测试环境设置为单个固定地址，例如 `http://127.0.0.1:8765/events`，必须与订阅完全一致 |
| `JARVIS_WEBHOOK_INTERVAL` | 扫描间隔，默认 `2s` |

主密钥缺失或未配置允许的目标时，订阅返回 HTTP 503 和业务码 5007，后台不投递。生产环境只配置可信接收方域名，保持本机测试例外为空，并限制出站访问。公网回调拒绝用户信息、查询串和片段。每次投递检查解析结果并直接连接已校验的公网 IP，按原主机名验证 TLS 证书。禁用代理及跳转。可参考 [OWASP SSRF 防护建议](https://cheatsheetseries.owasp.org/cheatsheets/Server_Side_Request_Forgery_Prevention_Cheat_Sheet.html)。

账号须开通 `open:webhook` 才能管理订阅。投递时会再次检查该权限和应用的逐库 `READ_DOCUMENTS` 授权。在工作台应用卡片选择“订阅”，填写地址及事件。每个应用一个订阅，覆盖已获文档查看权限且对外开放的库。平台也可使用 Bearer 认证访问 `GET /api/applications/webhook?appId=...` 查询状态、相同路径 DELETE 取消，或向 `PUT /api/applications/webhook` 提交以下 JSON。

```json
{
  "appId": "91d9bc51-24e5-4895-8d95-84a5251c990c",
  "url": "https://hooks.example.org/events",
  "events": ["DOCUMENT_UPDATED", "INDEX_COMPLETED", "INDEX_FAILED", "REBUILD_COMPLETED"]
}
```

保存后立即复制 `data.secret`。每个订阅的密钥由服务端主密钥和随机订阅标识派生。重复保存会替换订阅，旧密钥及待发送记录随之失效。变更主密钥需重新签发订阅并更新接收端。订阅查询仅返回配置、待投递数量及近七天成功与失败统计。

| 事件 | 触发时机 |
| --- | --- |
| `DOCUMENT_UPDATED` | 新增引用、改名或更新原文件版本 |
| `INDEX_COMPLETED` | 发布文档切片成功 |
| `INDEX_FAILED` | 文档进入最终失败状态 |
| `REBUILD_COMPLETED` | 整库新索引切换成功，此时 `documentId` 为空 |

投递使用 POST 和 JSON。仅发送 `eventId`、`event`、`occurredAt`、`appId`、`knowledgeBaseId` 与 `documentId`。数据库事务内写入事件，提交后异步投递，发送前复核权限。授权失效、订阅撤销或对应资源消失时取消待发事件。每实例最多同时投递 4 条。成功接收应及时返回 2xx，其余状态或连接失败后按 10 秒、60 秒、5 分钟和 30 分钟间隔重试。事件可能重复或乱序，接收端按 `eventId` 幂等处理，必要时查询当前文档状态。

### 本机验签接收器

将 [receiver.py](../sdk/python/receiver.py) 与本机测试 URL 配套使用。服务端选用上述 `http://127.0.0.1:8765/events`，接收端以 `JARVIS_WEBHOOK_SIGNING_KEY` 读取保存订阅时显示的密钥。两端分别配置，接收端无需服务端主密钥。

```bash
read -r -s -p '订阅签名密钥: ' JARVIS_WEBHOOK_SIGNING_KEY
export JARVIS_WEBHOOK_SIGNING_KEY
python sdk/python/receiver.py
```

验签使用接收到的原始 HTTP 正文。拼接十进制 Unix 秒时间戳 `X-Jarvis-Timestamp`、英文句点和原始字节，使用订阅密钥的 UTF-8 字节计算 HMAC-SHA256，结果转小写十六进制并加 `sha256=` 前缀，与 `X-Jarvis-Signature` 做恒定时间比较。示例接受五分钟内的请求，内存去重仅用于本地验证。生产环境需持久化事件标识并与业务操作一同提交。

## 验证范围

2026-12-26 使用 JDK 25、独立 PostgreSQL/pgvector 模式及 Redis 测试实例验证。HTTP 测试使用本机模拟向量服务和本机签名回调，不接触生产实例。源码见 [AuthHttpTest](../knowledge-base/src/test/java/com/serliunx/langchain/knowledge/controller/AuthHttpTest.java) 和 [回调目的地址测试](../knowledge-base/src/test/java/com/serliunx/langchain/knowledge/service/impl/ApplicationWebhookSenderTest.java)。

- 覆盖旧版授权、密钥轮换和过期、逐库权限、限流、日志隔离、幂等冲突、批量检索、原文定位和禁用切片。
- 真实文件替换使版本递增并触发独立事件。回调首次返回 503 后再次送达，事件标识保持一致。
- 官方 TypeScript MCP SDK 1.32.3 通过 Streamable HTTP 协商 2025-11-25 并完成五个工具调用。停用应用后，五项访问均被拒绝。
- Java 25、Python 3.13、Node.js 22 示例连接临时 HTTP 服务完成知识库分页、检索和上下文读取。另用三套 SDK 分别验证幂等上传、重复请求返回同一文档及批量检索。
- [开放能力集成测试](../sdk/tests/) 验证知识库列表、限定文档的关键词检索、命中切片的原文定位和 Excel 求和。测试库需包含一份已就绪的 Excel，表头为“商品”和“金额”，金额列含 12.5、25 两条记录。为账号开通 `open:kb:list`、`open:search`、`open:chunk:context` 和 `open:table:query`，并授予应用在该库的 `SEARCH` 与 `READ_DOCUMENTS` 权限。除常规应用凭据外，设置 `JARVIS_TEST_LIBRARY` 和 `JARVIS_TEST_TABLE` 为知识库和文档引用标识。

```bash
python sdk/tests/knowledge_smoke.py
node --experimental-strip-types sdk/tests/knowledge-smoke.mts
javac -encoding UTF-8 -cp "$JARVIS_JACKSON_CP" -d target/sdk sdk/java/Jarvis.java sdk/tests/KnowledgeSdkSmoke.java
java -cp "target/sdk:$JARVIS_JACKSON_CP" KnowledgeSdkSmoke
```
- 在 1376 像素浅色和 375 像素深色浏览器中检查应用管理、按应用和知识库查询记录、MCP 文档。验证了应用创建、授权修改、建库限制、密钥轮换、停用与删除。未对真实外网接收器、生产反向代理或外部模型执行验证。
