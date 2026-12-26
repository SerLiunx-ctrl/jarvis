# 检索、评测和图谱

## 从一次检索开始

1. 在知识库中添加文档，等待至少一份文档发布索引。重新排队、重建或失败期间，已发布的兼容切片仍可检索。被禁用的切片不会进入结果、扩展上下文或共现图。
2. 打开游乐场，在左侧选择一个或多个知识库。保持“继承”会分别使用各库配置。第一次调试可先选择“关键词”，用原文中的产品名或技术词检索，无需调用问题向量服务。
3. 在右侧输入问题并点“开始检索”，也可按 Ctrl + Enter 或 ⌘ + Enter。结果默认按综合相关性排列。所有命中库都计算了向量时，可切换为按余弦相似度查看，切换不会重新发起检索。
4. 展开“检索诊断”，核对各库实际模式、返回上限和各路候选数。点“查看来源”查看标题、位置、命中切片及前后文。“预览原文”会将 PDF 页码或 Excel 工作表和单元格范围交给原文预览器。
5. “历史”保留本次页面会话中最近 12 个不同的成功请求。选中记录可恢复问题、范围和参数，再次检索时重新鉴权。页面切换时保留最近一次结果。刷新页面会清空这些内存数据。

平台接口使用账号的 Bearer 会话。应用用 `X-App-Id`、`X-App-Key` 调用 `POST /api/open/v1/knowledge-bases/search`。应用必须对所有目标库同时具有检索权限，且各库对外开放。任一目标缺少授权或不可用时整次请求返回 HTTP 404 和业务码 3002。平台会验证全部目标归当前账号所有。缓存命中也需要先校验权限。筛选项只在已授权的知识库内匹配。

## 选择和保存策略

打开知识库详情的“检索配置”标签，可为当前库保存默认参数及筛选。游乐场只修改本次请求。每个参数单独继承，优先级依次为请求、库设置、服务端全局配置。旧版请求顶层的 `topK` 优先于 `strategy.topK`。多库没有指定统一条数时，取各库生效上限的最大值作为全局上限，同时遵守每个库自身上限。

| JSON 字段 | 全局配置后缀 | 默认值 | 生效规则 |
| --- | --- | --- | --- |
| `mode` | `mode` | `HYBRID` | `VECTOR` 仅向量，`KEYWORD` 仅标题与正文，`HYBRID` 可使用三路 |
| `topK` | `top-k` | 5 | 1 到 20 的整数 |
| `minScore` | `min-score` | 0 | 综合相关性下限，0 到 1，包含边界 |
| `vectorWeight` | `vector-weight` | 1 | 向量权重 |
| `keywordWeight` | `keyword-weight` | 1 | 正文关键词权重 |
| `titleWeight` | `title-weight` | 1 | 标题权重 |
| `rerankModel` | `rerank-model` | `LOCAL` | `LOCAL` 或 `RRF`，两种模型都在本地运行 |
| `contextWindow` | `context-window` | 0 | 同一文档前后各取 0 到 5 片，按序号返回，不包含命中片 |
| `deduplicate` | `deduplicate` | `true` | 同文档同章节的重复及相邻高度重叠切片保留排名更高的一项 |

全局配置前缀为 `jarvis.knowledge.search`。可在外部 Spring 配置文件中设置，例如将全局返回条数设为 8。

```yaml
jarvis:
  knowledge:
    search:
      top-k: 8
      mode: HYBRID
      rerank-model: LOCAL
    search-metrics:
      store-missed-questions: false
```

每个通道的权重范围为 0 到 100，0 表示关闭。当前模式至少要保留一路正权重。各路最多取 `max(30, 3 × 全局上限)` 个候选。同一模型且输入文本相同的组可复用一次问题向量。检索仍要求已发布索引的供应商、模型、维度与当前库配置兼容。仅对授权范围内、符合筛选条件且包含启用切片的有效文档核对模型。此范围内存在已发布索引但完全不兼容时，整次检索返回 HTTP 409，需先重建索引。检索期间若发布版本或可见范围发生变化，则返回 HTTP 409、业务码 1007，客户端可重新发起检索。缓存命中和开放批量检索同样复核版本。

- `RRF` 按各路名次计算加权倒数排名。第 `r` 名贡献 `11 / (10 + r)`，未召回的通道贡献 0，最后除以启用通道的权重和。
- `LOCAL` 按 40% 加权倒数排名、60% 各路相关性加权平均计算基础得分。向量相关性将余弦相似度从 [-1, 1] 线性映射到 [0, 1]，标题和正文分别采用查询词覆盖率。当标题权重不低于其他通道时，完整标题命中的分数映射到 [0.9, 1]。启用标题通道的其他结果映射到 [0, 0.9]。
- 两种策略的分数分布不同。切换策略时，建议先把最低相关性设为 0，查看代表性问题的分数与命中情况，再调整门槛。当前仅内置这两种本地重排模型。

## 接口和诊断

以下路径基于 `/api/knowledge-bases/search`。列表页码从 1 开始，默认 `page=1&size=20`，`size` 上限 100。请求示例中的标识请替换为当前账号的真实标识。

| 方法和后缀 | 用途 |
| --- | --- |
| `POST` 基础路径 | 单库或多库检索 |
| `GET /strategy?knowledgeBaseId=...` | 读取合并全局默认值后的有效策略 |
| `PUT /strategy` | 用 `knowledgeBaseId`、`strategy`、`filters` 完整替换库设置。仅传库标识恢复全局默认并清空默认筛选 |
| `GET /evaluations` | 分页读取评测集和问题 |
| `POST /evaluations` | 新建评测集，携带 `evaluationId` 时更新 |
| `DELETE /evaluations?evaluationId=...` | 删除评测集及其全部运行报告 |
| `POST /evaluations/run` | 同步执行评测并保存报告 |
| `GET /evaluations/history?evaluationId=...` | 按完成时间倒序分页读取报告 |
| `GET /graph?knowledgeBaseId=...&term=Redis` | 查询单库关键词共现图，`term` 可省略 |
| `GET /metrics?range=7d` | 查询平台与开放接口的检索性能 |

以下检索在指定库中查找具有“运维”或“内部”标签、格式为 Markdown 或 PDF、在指定时间段加入知识库的文档。

```json
{
  "knowledgeBaseIds": ["7cc5ef53-9881-4bbc-90c0-d992846c518b"],
  "question": "Redis 缓存何时失效？",
  "strategy": {
    "mode": "HYBRID",
    "topK": 5,
    "contextWindow": 1,
    "minScore": 0.2
  },
  "filters": {
    "tags": ["运维", "内部"],
    "formats": ["MARKDOWN", "PDF"],
    "from": "2026-12-01T00:00:00+08:00",
    "to": "2027-01-01T00:00:00+08:00"
  }
}
```

`knowledgeBaseIds` 与旧字段 `knowledgeBaseId` 二选一，问题上限为 1200 个 Unicode 码点。`filters.documentIds` 填知识库文档引用标识，区别于账号原文件标识。标签取原文件的当前标签。时间按文档引用的创建时间筛选，包含 `from`、不含 `to`。同一数组内任一匹配，字段间同时满足。未传字段继承库设置，空数组清除该字段的默认筛选。文档、标签和格式各最多 100 项。

响应在 `data` 中包含以下信息。

- `requestId` 和 `elapsedMs` 属于当前请求。`cache` 的 `HIT`、`MISS`、`SKIPPED`、`ERROR` 分别表示命中、未命中、跳过、缓存访问异常。缓存异常会回退到直接检索。
- `libraries` 给出各库生效策略和最终命中条数。`EMPTY` 表示没有已发布索引，`NO_MATCH` 表示没有进入最终结果，`HIT` 表示命中。排查 `NO_MATCH` 时还应检查筛选、门槛和全局条数。
- `diagnostics` 按共用召回的库、模型、输入版本和通道列出候选数与耗时。`embeddingMs` 仅在实际生成向量的那一路计时。缓存命中时诊断沿用原检索记录。
- `records` 中的 `score` 是综合相关性，`similarity` 是余弦相似度，未执行向量计算时该值为 0。`ranks` 按 `TITLE`、`BODY`、`VECTOR` 提供从 1 开始的通道名次。`context` 不占用 Top K。`chunkIndex` 从 0 开始，页面显示时加 1。

## 评测与对比

在知识库详情的“检索评测”标签中新建评测集。同一账号可从不同库的详情页面查看和使用该评测集。每题选择预期文档或精确切片，也可指定多个预期目标。整篇文档作为目标时，任一切片命中即可。同一目标多次命中只算一次。文档和切片分别计数，同时选择两者会计为两个目标。文档重建后切片标识可能变化，应复查精确切片标注。

保存后添加对比方案。每组独立选择一个或多个知识库和临时策略，建议固定相同 Top K 以便横向比较。每个评测集支持 1 至 100 题，单次运行 1 至 4 组。系统先核对所有目标库的权限，再逐组逐题调用检索。评测跳过结果缓存，不写入线上检索统计。执行为同步请求，慢模型和大批次可能需要更长时间。途中报错会结束本次运行，只有全部完成才保存报告。

| 指标 | 计算方式 |
| --- | --- |
| Hit@K | 前 K 条中至少命中一个预期目标的题目占比 |
| Recall@K | 每题计算已命中目标数除以预期目标数，再对全部题目取算术平均 |
| MRR | 每题取第一个正确结果的名次倒数，未命中计零，再取平均 |
| 平均耗时 | 每题服务端检索耗时的算术平均，单位毫秒 |
| P95 | 耗时升序排列后取第 `ceil(0.95 × 题数)` 项，名次从 1 开始 |

展开评测报告可逐题查看首个正确名次和返回的文档、切片。历史报告保存问题、当时的方案与配置、命中标识和文件名，不保存命中切片正文。更新题目不会覆盖历史报告。删除评测集会同时删除关联报告。

## 轻量图谱

打开知识库详情的“知识图谱”标签，可指定最长 80 字的中心词。系统实时读取该库最近发布的至多 500 个匹配切片，提取标题和正文中的技术词、中文短语和长中文片段的相邻双字，每片最多保留 16 个不同词条。节点表示涉及的切片数，边表示同一切片内共同出现的次数，最多展示 20 个节点和 60 条关系。窄屏仅显示与选中词条相连的边。点击词条或共现项可查看至多三处证据并定位到原文。`truncated=true` 时仅分析了部分匹配切片，可缩小查询范围。

图谱计算使用当前兼容且未禁用的已发布切片，不使用检索策略中的默认筛选。共现仅代表文本位置关联，不能据此确认语义或因果关系。

## 监控、缓存与隐私

- `/api/knowledge-bases/search/metrics` 支持 `range=24h|7d|30d`、`source=PLATFORM|OPEN_API`，以及互斥的 `knowledgeBaseId` 和 `multiOnly=true`。多库检索按一次请求计量，单库筛选只统计仅访问该库的请求。分钟指标后台批量写入，保留 32 天。P50 和 P95 展示延迟桶上界，缺少样本时为空。
- `/api/workspace/charts?days=7` 支持 1 到 30 天。热门库和未命中问题按实际参与的库次汇总，显示排名前十项。一次检索涉及两个库会为每库各累计一次。请求整体没有返回结果时，才为参与库累计未命中。仅统计成功返回的线上检索。
- 命中请求只保存计数。未命中摘要按库和日期聚合，最多保留 160 个 Unicode 码点，按天清理并保留最近 32 个自然日。规则会隐藏疑似凭据、链接、常见邮箱和长号码，仍可能遗漏敏感信息。可将 `jarvis.knowledge.search-metrics.store-missed-questions=false`，此后仅保存统一占位和计数。此开关不追溯清除旧摘要，也不影响用户主动保存的评测集。
- Redis 缓存键使用账号、范围、生效策略与筛选、问题、数据库版本的摘要。缓存值包含命中切片正文与扩展上下文。`JARVIS_KB_SEARCH_CACHE_TTL` 默认 `5m`，设为 `0s` 可关闭。策略更新、文件标签变化、切片变更和新索引发布会使旧版本失效，旧值仍按原有效期过期。

## 验证记录

2026/12/26，在项目根目录使用 JDK 25、独立的 PostgreSQL（含 pgvector）和 Redis 实例完成检索专项验证。HTTP 测试使用本地向量服务桩，验证请求、响应和排序逻辑，不评判真实模型质量。

| 验证对象 | 结果 |
| --- | --- |
| `AuthHttpTest` 中的 15 项检索及接口文档测试 | 全部通过。覆盖三种模式、策略继承与重置、请求覆盖、加权 RRF、标题命中、去重开关、相邻上下文、时间边界、标签变更、格式、缓存、跨库授权、账号隔离、评测报告与图谱证据 |
| `KnowledgeSearchLabServiceTest` 的 3 项单元测试 | 全部通过。验证 Spring 全局配置绑定、逐项覆盖、无效权重、评测均值及 P95、中文并列短语拆分和共现证据 |
| `KnowledgeSearchActivityRecorderTest` 的 2 项单元测试 | 全部通过。验证关闭摘要、常见凭据与联系方式隐藏、Unicode 限长 |
| `frontend-kb` 的 TypeScript 检查 | `tsc --noEmit` 通过 |
| Chrome 无头浏览器专项验收 | 临时账号创建两个库，上传并索引 Markdown。通过多库文档、标签、格式和时间组合筛选，缓存诊断，排序与高亮，原文预览、定位和返回，未命中，库配置保存，两题两组评测及图谱交互验证。检查了 1440 像素亮色桌面、390 和 320 像素暗色窄屏 |

复测时预先配置测试专用的 `JARVIS_TEST_DB_URL`、`JARVIS_TEST_DB_USER`、`JARVIS_TEST_DB_PASSWORD`、`JARVIS_TEST_REDIS_URL`。缺少环境变量时 HTTP 用例会跳过。以下 PowerShell 命令从项目根目录运行。

```powershell
mvn -q -pl knowledge-base -am '-Dsurefire.failIfNoSpecifiedTests=false' '-Dtest=AuthHttpTest#verifies*+searches*+blends*+fillsTop*+retrievesBody*+ranksThe*+promotes*+cachesSearch*+reportsSearch*+documentsAuthentication*+documentsOnlyOpen*,KnowledgeSearchLabServiceTest,KnowledgeSearchActivityRecorderTest' test
Set-Location frontend-kb
& ./node_modules/.bin/tsc.cmd --noEmit
```

## 检索调优

在知识库详情打开「检索调优」。维护规则需要 `kb:tuning`，规则变更在同一事务内更新库的检索版本。每库最多 500 条规则。平台、应用与评测使用相同的调优管线，协作和应用使用各自的文档授权范围。

- 同义词按主词及别名双向展开。例如将 PVE、Proxmox VE、虚拟化平台放在同一组。支持跨语言别名，按 NFKC 和大小写归一，英文技术词保留边界。每组最多 8 个别名，同一问题每库最多额外召回 8 次。
- 置顶、降权和屏蔽按完整问题匹配。置顶将目标文档首个有效候选设为 1，降权将综合分乘以 0.25，屏蔽在 SQL 召回前生效。多个规则冲突时屏蔽优先，其他操作取最近更新的规则。未授权、过期、归档、禁用或被筛选掉的内容不会被置顶。置顶需匹配至少一个通道，最多额外探查 8 份库内目标。
- 游乐场勾选「精确表达式」。平台与应用请求都可以传 `"question": "expr:\"Proxmox VE\" AND (i915 OR vfio-pci) -测试"`。表达式在标题和正文内按子串匹配，忽略大小写并执行 NFKC 归一，保留标点。双引号限定短语，NOT 或前缀减号排除，空格等同 AND，支持括号，优先级为 NOT、AND、OR。最多 32 个词项和 12 层嵌套。显式表达式跳过别名和模型改写，候选仍按检索策略评分。
- 点击「得分明细」查看 `scoreDetails`。向量、正文、标题、名次融合、标题奖励、模型、人工干预这七个数值已经折算权重，相加得到 `score`。检索诊断的 `trace` 另显示同义词、精确表达式、分数过滤、去重和条数截断统计。命中的 `indexedVersion` 标明原件版本，`latestVersion` 为当前版本，`outdated` 表示版本未知或已有新版。

平台路径前缀为 `/api/knowledge-bases/search/tuning`，使用账号 Bearer 凭证。

| 方法与路径 | 参数与行为 |
| --- | --- |
| GET 前缀 | `knowledgeBaseId` 必填。按 `kind`、`keyword`、`page`、`size` 筛选及分页 |
| POST 前缀 | 提交 `knowledgeBaseId`、`kind`、`phrase`、`enabled`。SYNONYM 指定 `aliases`，PIN、DEMOTE、HIDE 指定 `documentId`。带 `id` 完整替换原规则 |
| DELETE 前缀 | 查询参数为 `knowledgeBaseId` 和 `ruleId` |
| GET 或 DELETE `/monitor` | 用 `knowledgeBaseId` 查询或停止监测。停止后保留运行报告 |
| POST `/monitor` | 提交 `knowledgeBaseId`、`evaluationId`、`tolerance`。默认容差 0.05，即允许下降 5 个百分点 |
| POST `/monitor/run` | 提交 `knowledgeBaseId`。`accept=true` 采用最近成功报告作为基线，默认立即重测 |

### 自动回归评测

每库订阅一个本账号的评测集。读取与停用需要评测权限，运行还需 `kb:search`。首次成功结果作为基线。后台每 5 秒领取一个到期计划，同一计划每隔至少 30 秒比较一次生效文档和检索版本。新索引发布、词典更新、检索配置或有效文档范围变化都会触发重测。编辑题目会重建基线。Hit@K、Recall@K、MRR 任一相对基线的绝对下降超过容差时标为「质量下降」。P95 仅供参考。报告保存在「检索评测」，失败后默认一小时再试，可手动触发。每题计入日额度并遵守并发限制，评测跳过线上结果缓存和统计。

### 以文搜图与以图搜图

游乐场使用「以文搜图」将召回格式限定为 PNG 和 JPEG。「以图搜图」一次选择一个库。两个接口都通过 multipart 提交 `knowledgeBaseId`、`file` 及可选 `topK`，图片最大 12 MiB、1600 万像素。样图不写入原件库，操作需检索及上传权限。

- `POST /api/knowledge-bases/search/image/appearance` 使用 8 × 8 个空间分区的 RGB 正反通道生成本地 384 维向量，以 pgvector 余弦相似度检索构图和颜色。不调用外部模型。后台每 5 秒最多处理四份有效且已发布的独立图片，按版本归属和向量化并发门槛领取。原件替换期间只检索版本一致的图片，返回 `indexed`、`pending` 和 `failed`。此通道只考虑所选库与条数。
- `POST /api/knowledge-bases/search/image` 额外需要 `document:ocr`，调用库配置的图像描述或 OCR 提取查询文本，复用库内文字向量与混合检索。识别结果按普通查询处理，消耗识别及检索额度。未启用视觉模型且样图没有可识别文字时，使用外观检索。

### 可选 HNSW 索引

默认仍使用精确向量扫描。大库管理员可在业务 schema 中按已用向量维度执行 `psql -v dims=1024 -f scripts/install_kb_hnsw.sql`，单独连接执行，支持 1 至 2000 维。确认脚本返回 `available=t` 后将后端 `jarvis.knowledge.search.hnsw-dimensions` 设为已建立索引的维度列表，例如 `768,1024`。脚本输出索引大小、扫描和读取计数。数据库根据实际行数与过滤条件自行决定是否使用索引，小库常会选顺序扫描。候选条数不足时再做精确扫描，布尔表达式始终走精确扫描。近似查询可能影响排序和召回率，启用前后可用同一题集对比命中与 P95。取消该配置即可恢复默认策略。
