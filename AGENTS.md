# Jarvis 项目约定

## 模块职责

- 项目使用 Java 25 和 Maven 多模块构建。根 `pom.xml` 统一管理共用依赖版本。
- `framework-common` 提供 `ApiResult<T>`、业务码和通用接口异常。Servlet 业务模块可显式导入 `ChineseWebErrorConfiguration` 使用中文错误响应，并按需导入 `OpenApiConfiguration` 和 `ChineseSwaggerUiConfiguration` 使用中文接口文档。
- `framework-security` 提供密码编码、Redis 会话、Bearer 错误处理和可选的 JWT 支持。使用 Redis 会话的业务模块依赖 `framework-redis`，显式导入 `SessionSupportConfiguration`，使用 `SessionService` 校验 Bearer 令牌，并在自身的安全配置中设定接口放行规则。
- `framework-mybatis` 提供 MyBatis-Plus Starter、自动配置及 PostgreSQL UUID 类型映射。业务模块通过依赖该模块接入 MyBatis-Plus，在自身模块定义数据源、Flyway 迁移和业务 Mapper。
- `framework-redis` 提供 Spring Data Redis Starter。业务模块按需引入，在各自的应用配置中设置 Redis 连接，并使用 Spring Boot 自动配置的 `StringRedisTemplate` 读写字符串数据。
- `framework-permission` 提供权限声明与检查上下文。账号、角色、授权和应用范围的持久化及策略解析由业务模块实现。
- `framework-quota` 提供 PostgreSQL 窗口计数和 Redis 并发租约，业务模块负责定义资源、额度、计量边界与迁移。
- `framework-model` 提供可复用的模型服务连接、能力探测、对话、重排和图像调用。模型目录、连接授权及费用记录归业务模块管理。
- `framework-s3` 提供 AWS SDK v2 的 `S3Client` 自动配置。业务模块通过 `jarvis.s3` 配置连接，存储桶及对象键由各模块管理。
- `knowledge-base` 负责资料管理、索引、检索与来源证据。检索可以使用查询改写、重排和相邻切片上下文。
- `agent` 是独立业务模块，按需复用框架模块。助手会话、自动选库、生成式问答、工具编排和助手任务归 `agent`，不得在 `knowledge-base`、`frontend-kb`、知识库开放接口或 SDK 中实现。

## 业务分层

| 包 | 职责 |
| --- | --- |
| `controller` | 处理 HTTP 请求、鉴权上下文、HTTP 状态及接口文档，构造注入 Service 接口。 |
| `service` | 定义业务接口，例如 `AuthService`。 |
| `service.impl` | 实现业务接口，例如 `AuthServiceImpl`。使用 `@Service`，通过构造器注入 Mapper 及所需组件，负责校验、业务流程和数据转换。 |
| `mapper` | 定义 MyBatis-Plus Mapper，例如 `AccountMapper extends BaseMapper<AccountEntity>`。业务增删改查优先使用 `BaseMapper` 和 Lambda Wrapper，结果字段使用框架自动映射。 |
| `entity` | 定义数据库表映射，例如 `AccountEntity`。 |
| `dto` | 定义接口请求或响应需要的数据结构，例如 `AccountResponse`。 |

账号注册在同一事务内使用 `BaseMapper.insert` 写入、`selectById` 读取生成的账号数据。用户名唯一约束负责并发重名检查，冲突返回 HTTP `409` 和业务码 `2003`。普通账号查询默认排除密码哈希列，登录查询按需读取。

知识库所有者取自当前认证账号。知识库的查询、修改和删除均使用账号标识限定 Mapper 条件，访问其他账号的知识库时按资源不存在返回 HTTP `404` 和业务码 `3002`。平台列表支持按名称、当前向量模型、绑定应用或绑定状态组合筛选，按库设置和文档引用的最近修改时间降序分页，并返回应用关系与文档引用数量。平台知识库文档列表支持按文档名称、格式和索引状态组合筛选。

应用由账号创建和管理，可绑定同一账号的多个知识库，一个知识库也可授权给多个应用。已有知识库需要在平台显式授权。应用创建知识库时，新库归应用所属账号，新库和对当前应用的授权在同一事务内保存。应用能读写已绑定且开启对外访问的知识库。知识库默认开启对外访问，账号可在平台关闭或重新开启。关闭期间所有应用均无法访问，账号仍可在平台内管理和检索知识库。

原文件按账号管理，一个文件可被多个知识库引用。知识库文档表示独立的引用和索引状态，操作先校验知识库归属，并限定对应文档标识。新文件使用 S3 对象键 `knowledge-files/<账号标识>/<文件标识>`，未配置 S3 存储桶时保存到本地 `files/<账号标识>/`。旧文件沿用原存储桶及路径。引用从同一份原文件读取内容，移除引用或删除知识库只清理相关索引。删除仍有引用的文件返回 HTTP `409` 和业务码 `6002`。原文件上传随事务回滚清理，删除在事务提交后清理。

知识库新增文档引用后为 `PENDING`，由知识库定时任务从数据库领取。读取和向量化在数据库事务外执行，发布切片和更新为 `READY` 在同一事务内完成。任务领取标识和租约用于验证写回权限，文档引用删除时级联清理切片。Flyway 迁移使用 PostgreSQL 的 pgvector 扩展。Embedding 供应商、模型、维度和服务地址由 `jarvis.knowledge.embedding` 配置，默认使用 Ollama。

平台和开放接口均可在 `/documents/reindex` 提交单文档重建或失败重试，JSON 请求体包含 `knowledgeBaseId` 和 `documentId`。`READY` 或 `FAILED` 文档沿用原索引配置重新排队，返回 HTTP `202` 和业务码 `200`。已有任务时返回 HTTP `409` 和业务码 `4005`。`status` 与 `indexAttempts` 表示当前任务进度，`indexedAt` 与 `chunkCount` 表示最近一次成功发布的索引。排队、处理和失败期间，已发布的兼容切片仍参与检索和切片查询。

平台和开放接口的文档响应均包含 `indexProgress`，提供任务阶段、当前尝试已向量化的切片数、切片总数和更新时间。阶段与批次进度由持有有效租约的任务更新，自动重试以及手动重试和重建重新排队后从零计数。前端打开文档详情立即读取，等待或处理中每 30 秒查询一次，任务结束时停止轮询。成功发布切片后才显示完成。

文档上传支持 UTF-8 的 TXT、Markdown 和未加密的 Word DOC、DOCX。Word 文件保存前核对文件头，异步索引通过 Apache POI 提取正文与表格文字，并将可识别的 Word 标题用于切片标题路径。格式无法解析或超出解压限制的文档直接进入 `FAILED`，记录中文失败原因。

Excel XLS、XLSX 使用 Apache POI 提取单元格显示值和保存的公式结果，按工作表和连续数据行切片，并在可识别时将表头附到数据行。带文本层的 PDF 使用 Apache PDFBox 逐页提取，纯扫描件提示需要 OCR。两种格式的切片和检索响应提供原文定位字段，PDF 使用从 1 开始的 `pageNumber`，Excel 使用 `sheetName` 和 A1 格式的 `cellRange`。

知识库使用 LangChain4j 调用 Embedding 模型、选择句子切点，并通过 ContentRetriever 组织标题、正文关键词和向量召回。多库检索先校验全部知识库归属或应用授权，在各库已发布且与本库当前配置兼容的索引中，按向量模型和输入版本归组召回。同模型及相同输入文本可以共享问题向量。每路召回取 30 与三倍 topK 中的较大值。ReRankingContentAggregator 先融合各路名次，再结合标题与正文的查询词覆盖率在本地重排。完整标题命中优先，同一文档同一章节的重复和相邻高度重叠切片只保留排序靠前的一条，最多返回全局 topK 条。响应包含来源知识库，similarity 表示切片与问题向量的余弦相似度。

平台和应用检索在权限校验后按账号、知识库范围、有效设置、数据库版本、问题和 TopK 使用同一套 Redis 结果缓存。`JARVIS_KB_SEARCH_CACHE_TTL` 默认 `5m`，设为 `0s` 可关闭。知识库更新、文档加入或移除、文档改名和新索引发布都在业务事务内更新版本。事务提交后旧版本缓存不再命中，缓存条目按原有效期过期。重建排队及执行期间仍可复用旧索引结果。检索错误不写入缓存，缓存读写不可用时由检索服务直接计算。

正文关键词由 PostgreSQL 根据切片原文生成并通过 GIN 索引召回。正文和问题先进行 NFKC 归一化并忽略英文大小写。中文连续文本按相邻双字匹配。技术词保留连字符、下划线和点，正文中的复合词也支持按组成部分命中，例如使用 i915 检索 i915-sriov-dkms。

向量输入版本随文档持久化。旧版本使用原始切片，新版本把标题路径加入文档输入，并为 Nomic 模型分别添加文档与问题任务前缀。检索按输入版本生成对应的问题向量，分别召回并融合排名。

全局配置提供向量模型和切片参数的默认值。知识库持久化自己的模型、维度及切片配置。上传时可覆盖切片长度与重叠长度，文档保存当次实际使用的配置，供异步索引及失败重试读取。检索使用所属知识库的向量模型，只有同供应商、模型、维度的索引参与查询。模型服务地址及密钥由服务端连接配置管理。

切片长度和重叠长度按 Unicode 码点计数。普通段落、Markdown 和 Word 标题及连续长段均在相邻切片间携带上一片尾部，重叠内容计入切片长度上限。切片的标题路径取新增正文所在的章节。

## 权限与配额

- 首个超级管理员由部署配置 `JARVIS_ADMIN_BOOTSTRAP_ACCOUNT_ID` 指定已有账号，只初始化一次。管理端仅超级管理员可用，管理权限不改变业务数据归属。必须保留至少一位启用的超级管理员。
- 账号权限以角色并集为基础，账号例外可覆盖角色，拒绝优先。新增平台和应用接口均要声明相应权限，同步更新权限目录、内置角色、前端、中文 OpenAPI 和测试。账号权限在每次请求时检查，不能只依赖菜单状态、登录时快照或缓存。
- 账号开放接口授权和应用逐库授权同时生效。停用账号撤销所有会话并阻止该账号的应用调用。权限与配额变更保留审计记录，不记录令牌或密钥。
- 额度由模板和账号单项覆盖决定，未设置继承，`-1` 不限，`0` 表示没有名额。已有应用自身调用上限仍用 `0` 表示不限。文件按实际对象及历史版本计量，多库引用不重复计入原文件用量。降低额度不能阻止释放资源。
- 平台与开放调用、评测和工具共用所属账号的资源上限。检索按问题扣日额度，缓存命中也计数，只有真正召回时才占用检索并发。索引、重建和手工向量化共享并发名额。所有后台任务领取必须考虑账号和集群上限。详见 [权限与配额](docs/access-control.md)。

## REST 响应与接口文档

- 业务接口使用固定 URL 路径，禁止在路径中声明资源标识等变量或使用 `@PathVariable`。查询和删除使用查询参数，JSON 提交使用请求体字段，文件上传使用 multipart 表单字段。资源标识使用语义明确的字段名，例如 `knowledgeBaseId`、`documentId`。
- JSON 业务 Controller 直接返回 `ApiResult<T>`。使用 `@ResponseStatus` 或 Servlet 响应设置实际 HTTP 状态。下载成功时使用 Servlet 响应输出原文件字节流。
- 响应包含 `data`、`code`、`message`。`code` 是独立业务码，成功统一使用 `ApiResult.success(...)` 生成 `200`。例如注册成功时，HTTP 状态为 `201`，响应中的 `code` 为 `200`。
- 列表接口统一使用 `page` 和 `size`，页码从 1 开始，默认第 1 页、每页 20 条，每页最多 100 条。前端把列表筛选条件随分页参数传给接口，数据库在归属范围内筛选后分页并统计匹配条数。响应的 `data` 使用 `PageResult<T>`，包含 `records`、`page`、`size` 和 `total`，超出末页时返回空记录和实际总条数。
- 失败时 `data` 为 `null`，通过 `ApiCode` 表示失败原因。框架错误使用 `CommonApiCode`，账号错误使用 `AuthApiCode`。为新的业务场景定义业务码时，沿用模块级定义并保留已有编号的含义。
- 接口提示和 Swagger 文档使用中文。修改接口时同步更新 OpenAPI 的请求、响应、字段说明及鉴权信息。Swagger 与 Apifox 使用 `bearerAuth` 定义的 HTTP Bearer 认证，Apifox 可通过 `/v3/api-docs` 导入接口。
- 知识库的 `POST /api/auth/login` 返回基于 Redis 会话的不透明访问令牌。客户端读取 `data.accessToken`，在受保护接口的 `Authorization: Bearer <token>` 请求头中原样传递令牌。`POST /api/auth/logout` 撤销当前令牌，成功时 HTTP 状态和业务码均为 `200`，`data` 为 `null`。Redis 会话服务不可用时，依赖会话的请求返回 HTTP `503` 和业务码 `1098`。
- Bearer 令牌由 Spring Security 过滤器统一校验。业务控制器通过 `SessionContext.requireAccountId()` 取得当前账号标识，退出登录通过 `SessionContext.requireAccessToken()` 取得当前令牌。控制器方法只声明各接口使用的查询参数、请求体和表单字段。
- `/api/account/settings/appearance` 用平台账号的 Bearer 会话读取和更新当前账号的外观设置。`themeMode`、`accent`、`lightTheme` 和 `darkTheme` 在 PostgreSQL 中一并更新。尚未设置的账号返回四个空字段，前端暂用访客偏好。登录后的修改保存至账号，访客设置仅保存在当前浏览器。
- `/api/applications` 下的应用管理接口使用平台账号 Bearer 会话。数据库只保留 AppKey 摘要，创建和轮换接口通过 `Cache-Control: no-store` 响应返回明文。轮换后旧密钥失效。
- `/api/files` 下维护账号文件列表、上传、详情、重命名、下载和删除。平台创建知识库可通过 `fileIds` 原子添加已有文件引用，也可调用 `POST /api/knowledge-bases/documents/link` 为已有库引用文件。旧的知识库文档上传会同时创建账号文件和库内引用。
- 平台和开放检索使用 `knowledgeBaseIds` 数组指定范围，兼容旧字段 `knowledgeBaseId`，两种字段二选一。
- 工作台通过 `GET /api/knowledge-bases/search/metrics` 查询账号检索性能，支持时间区间、单库、多库和请求来源筛选。通过校验和归属检查的检索按请求计数，开放接口统计归应用所属账号。后台按分钟聚合计数和耗时分布，按批写入 PostgreSQL，重复提交同一批次不重复累加。指标保留 32 天。P50 和 P95 采用耗时桶上界，缺少样本时返回空值。
- `/api/open/v1/**` 使用独立的 Spring Security 过滤链，从 `X-App-Id` 和 `X-App-Key` 请求头校验应用身份。应用可调用知识库的创建、分页、详情、修改、删除、文档上传、分页、详情、删除、索引重试和重建、切片分页和混合检索。开放知识库修改参数由开放接口单独定义，对外访问开关由平台账号管理。关闭、未授权和不存在的知识库均按资源不存在处理。两个鉴权请求头在 OpenAPI 的同一项安全要求中声明。Apifox 可通过 `/v3/api-docs/open-api` 导入开放接口，通过 `/v3/api-docs/platform` 导入平台接口。

前端 `/` 为公共首页，`/docs` 为可直接分享的开发者文档。账号登录后进入 `/workspace` 下的业务页面，公共文档路由可供访客访问，知识库业务请求仍须通过相应的账号或应用鉴权。

## 知识库扩展约定

- 文件按账号及内容摘要检索，历史版本保留独立存储对象。替换和恢复生成新版本，所有引用重新排队。人工维护切片的引用须先显式恢复自动切分才能覆盖原件。批量删除任一项有引用时整批回滚。
- 每次切片维护必须带上读取时的 `revision`，写入前重新校验账号、知识库、文档与版本。禁用项从召回、相邻上下文、图谱及对外切片中排除。人工切片在普通重建和整库迁移时保留。整库重建使用临时索引和逐文档租约，最终发布按库、任务、文档、快照顺序加锁并核对版本，失败保留原索引。
- 检索参数逐字段按请求、知识库、全局默认值继承。排序用综合得分 `score`。有效策略和筛选参与缓存键，账号和应用必须先校验全部目标库授权。评测跳过线上结果缓存和线上统计。
- 应用访问须校验有效期、额度、绑定及操作权限。旧版授权兼容原有权限，平台新建默认只读。Webhook 仅向已配置的目的地投递。MCP 共用开放接口授权，提供只读工具。新开放能力同步更新前端公开文档、OpenAPI 和相关 SDK。
- OCR、外部数据源与 Webhook 为可选部署项。数据源使用显式允许的主机和绑定账号的连接，敏感连接信息仅保留在服务端。详见 `docs/workspace.md`、`docs/retrieval.md`、`docs/open-platform.md` 和 `knowledge-base/SOURCES.md`。

- `knowledge_effective_document` 使用数据库时间判定文档有效区间。检索、缓存版本和图谱都需限定有效范围。文档自定义属性写入必须校验修订标识，查询按键值同时匹配。原件编辑按文件版本校验，影响所有引用。
- `/api/workflows` 提供任务中心、通知和原文维护。暂停及取消必须撤销任务写回凭证，停止后不能复活旧任务。文档索引阶段 `PAUSED` 和 `CANCELLED` 分别归属 `PENDING` 和 `FAILED`，保留兼容的顶层状态。
- `/api/library-versions` 管理版本和迁移。差异核对后用修订标识发布或回滚。迁移包新建私有库，不能复制外部访问授权、模型密钥与来源连接。新恢复的文档默认收紧协作权限，不覆盖其他库的原件。
- 协作查询先与可见文档范围取交集，缓存和计量隔离到调用人。公开目录仅返回已发布的项目，匿名阅读需有效的分享凭证。
- 详见 [知识工作流](docs/knowledge-workflows.md)、[模型管理](docs/models.md)、[知识分析](docs/insights.md) 和 [协作与分享](docs/collaboration.md)。

- 文档索引与原件版本分别维护。发布、归档、重建、回滚、恢复、手工维护均须检查审核和保护规则。检索与引用原文使用已发布版本，禁止将未审新版与旧切片混用。新增召回通道应复用知识库生效范围和应用文档授权，校验缓存失效条件。
- 恢复时重新检查归属、配额、原件版本和敏感处理，整库恢复默认关闭外部访问。不得把管理员身份作为读取其他用户资料的依据。存储清理仅操作本账号已复核的孤立对象。
- 解析配置和审批、回收及观测的接口边界见 [解析流水线](docs/processing.md)、[文档发布和运维](docs/publication-and-operations.md)。备份演练只使用独立目标，见 [备份说明](docs/backup.md)。

## Java 文档注释

所有顶层 Java 类型，包括类、接口、枚举、record 和测试类，均使用中文 Javadoc 说明用途，并携带指定作者和 `@since`。`@since` 使用该类型首次创建的本机日期，格式为 `yyyy/MM/dd`。修改已有类型时保留原日期。内部类型可按需要补充说明。

显式声明的 `public` 方法、公开构造器和接口中声明的方法均使用中文 Javadoc 说明用途，适用于静态方法和重写方法。根据方法契约说明参数、返回值、异常或副作用。

```java
/**
 * 用中文说明类型的用途。
 *
 * @author <a href="mailto:serliunx@yeah.net">SerLiunx</a>
 * @since yyyy/MM/dd
 */
```

## 验证与协作

- 使用 JDK 25 在项目根目录执行 Maven 构建。HTTP 集成测试通过 `JARVIS_TEST_DB_URL`、`JARVIS_TEST_DB_USER`、`JARVIS_TEST_DB_PASSWORD` 和 `JARVIS_TEST_REDIS_URL` 连接独立的 PostgreSQL 和 Redis 测试实例。
- 后端开发以指导用户为主，用户明确委托的后端工作由助手直接实现。前端由助手负责，具体工作按当前任务范围推进。
