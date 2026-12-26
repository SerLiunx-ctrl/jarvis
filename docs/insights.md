# 表格分析、图谱与知识健康度

知识库详情中的「表格分析」读取 Excel 原表。「知识图谱」从已发布切片中提取关系。「知识健康度」提供全库指标、重复内容和冲突证据。平台接口使用 Bearer 会话，开放表格接口同时校验 `X-App-Id` 和 `X-App-Key`。

## 表格分析

先在库中上传或引用 XLS、XLSX 文件。索引就绪后在「表格分析」选择文件并预览，检查工作表、表头行和列类型，再输入中文问题或设置结构化条件。页面显示本次实际执行的条件、参与统计的行数、分页明细及 A1 范围。

| 方法 | 地址 | 权限 |
| --- | --- | --- |
| GET | `/api/knowledge-bases/tables?knowledgeBaseId=…&name=…&page=1&size=20` | `kb:table`、`document:read`、`kb:search` |
| POST | `/api/knowledge-bases/tables/query` | 同上 |
| POST | `/api/open/v1/knowledge-bases/tables/query` | 账号 `open:table:query`，应用同时具有该库的 `SEARCH` 和 `READ_DOCUMENTS` |

列表返回 `data.records[].id` 文档引用和 `fileName`。开放调用可从原有开放文档列表获取文档引用。只接受目标库内有效且已就绪的 Excel 文档，模型必须与当前配置兼容，引用指向文件当前版本。人工编辑过切片、停用部分切片、未生效或已过期的文档都不能通过表格分析读取原件。对比基准也做相同检查。

### 查明细与统计

下例计算 2026 年 12 月金额大于 500 的各商品订单金额总和，按总和降序。文档标识使用库内引用 ID，请替换示例中的两个 UUID。

```json
{
  "knowledgeBaseId": "56f25c90-dbf0-4659-95b3-f0574b717644",
  "documentId": "18b423b5-d33e-48ba-a8d4-f1e6017f97b4",
  "sheetName": "订单",
  "headerRow": 2,
  "filters": [
    { "column": "下单时间", "operator": "MONTH", "value": "2026-12" },
    { "column": "金额", "operator": "GT", "value": "500" }
  ],
  "groupBy": "商品",
  "aggregate": "SUM",
  "metric": "金额",
  "sortBy": "VALUE",
  "descending": true,
  "page": 1,
  "size": 20
}
```

- 只传 `knowledgeBaseId` 和 `documentId` 可读取默认首张可见表。`headerRow` 从 1 开始，0 表示无表头。省略时从起始文字行识别，复杂合并表头可手工指定。字段使用列字母或唯一表头，遇到重复表头或与列字母重名时优先用列字母。`columns` 可选择最多 64 个输出字段。
- `filters` 最多 8 项，取交集。支持 `EQ`、`NE`、`CONTAINS`、`GT`、`GTE`、`LT`、`LTE`、`MONTH`、`EMPTY` 和 `NOT_EMPTY`。日期使用 `yyyy-MM-dd`，按日比较，月份使用 `yyyy-MM` 或 `1` 至 `12`。保留订单编号等文本的前导零。
- `groupBy` 选一个字段，`MONTH:下单时间` 可按年月汇总。`aggregate` 支持 `COUNT` 行数、`DISTINCT` 非空去重计数、`SUM`、`AVG`、`MIN`、`MAX` 和 `RATE`。除行数外须指定 `metric`。`RATE` 以匹配 `rateValue` 的行数除以全部匹配行数，返回百分数。`sortBy` 可选列或聚合值 `VALUE`。
- `summary.total` 反映全部匹配行。`groups` 和 `rows` 都按同一 `page`、`size` 分页，默认第 1 页 20 条，每页最多 100 条。`included` 代表实际参与统计的行数，空白与非数值对数值运算的影响会出现在 `warnings` 中。数值聚合基于单元格原值，十进制结果使用字符串，平均数最多保留 8 位小数，占比保留 6 位。原文行 `cells` 以列字母为键，保留文件中的显示格式。
- `question` 使用本地规则解析，不接受 SQL。例如「12 月份一共有多少笔订单」「查询金额超过 500 元的订单」「按月份统计销售额」「哪个商品的退款率最高」。退款率识别已退款、退款成功等状态或正退款金额。不同业务口径可直接选 `RATE` 并填匹配值。请检查返回的 `plan`，复杂复合条件建议直接用结构化字段。显式条件与从问题识别的筛选条件同时生效。
- 不执行公式、宏或外部链接。忽略隐藏工作表、行与列。公式使用文件已保存的结果，可能与重新计算后的结果不同。单张表最多读取 30 万个单元格、10 万个非空行、256 个有效列、8 Mi 个 UTF-16 单元，最多 2 万个分组。查询时读取原件，费用随表格大小变化。每次执行表格查询和多跳图谱检索均占用账号检索并发并计入检索日额度，翻页也会重新执行。

### 比较两张表

以 `compare` 为基准，当前表和基准表可以是同一文件里的不同工作表，也可来自同库的不同文档。

```json
{
  "knowledgeBaseId": "56f25c90-dbf0-4659-95b3-f0574b717644",
  "documentId": "18b423b5-d33e-48ba-a8d4-f1e6017f97b4",
  "sheetName": "本月",
  "key": "订单号",
  "compare": {
    "documentId": "18b423b5-d33e-48ba-a8d4-f1e6017f97b4",
    "sheetName": "上月",
    "key": "订单号"
  },
  "differencesOnly": true
}
```

两表的键必须非空且唯一。其他字段按表头对齐，默认比较当前表前 64 列，不比较仅存在于基准表的列。不能同时对比和聚合。`summary` 给出 `added`、`changed`、`removed`、`unchanged` 四种行数。`rows.records[].comparison.previous` 给出变更字段旧值。移除行的来源为基准表。返回的 `sheetName` 和 `cellRange` 可回到原件复核。

## 多跳图谱检索

`GET /api/knowledge-bases/insights/graph?knowledgeBaseId=…&question=订单服务&hops=2&page=1&size=20` 需要 `kb:graph`、`document:read`。问题最长 500 字符，跳数 1 到 3，默认 2。留空按邻接数量选取起始实体。适合「订单服务依赖支付服务。支付服务使用 Redis。」这类有显式主谓宾的内容。使用本地规则按句提取关系，在邻接表中双向扩展并避免循环。`paths.records` 包含路径中的实体和原始关系方向，各关系附文件、切片、页码或单元格范围及原文。图谱仅展示能在原文中核对的关系。

## 健康度与去重

- `GET /api/knowledge-bases/insights/health?knowledgeBaseId=…&kind=all&page=1&size=20` 需要 `kb:health`、`document:read`。`kind` 可选 `all`、`duplicate`、`conflict`。`metrics` 为全库文档、索引状态、有效切片与短切片指标。`coverage` 为可检索文档占全部文档的百分比，空库返回空值。
- 图谱和质量线索只读有效期内、已发布且模型兼容的启用切片。取近期约 500 份文档，每份最多 128 片，总计最多 2000 片，每片最多 2000 字符。图谱最多 8000 条关系、500 条路径。重复与冲突线索各最多 300 条。`truncated` 表示仅分析到部分数据，线索计数不能替代全量审计。
- 相同主体的不同数值、允许与禁止等规则冲突，会附两份文档的原文供复核。不同日期、单位、适用范围可能产生表面冲突，请结合上下文判断。
- 去重仅比较采集完整的启用正文，统一大小写、全半角和空白，比较三字片段集合的 Jaccard 相似度。分值不低于 0.78 时列为候选。高相似度也可能包含重要数字差异，不自动解除任何引用。
- 核对证据后可调用 `POST /api/knowledge-bases/insights/deduplicate`，另需 `document:delete`。提交 `knowledgeBaseId`、`keepDocumentId`、`keepRevision`、`keepChunkId`、`removeDocumentId`、`removeRevision`、`removeChunkId`。这些参数来自 `issues.records[].first` 和 `second`，由用户决定保留哪一份。服务端锁定库及两份文档，重新校验证据和正文相似度，仅解除指定库内引用及索引，保留原文件与其他库引用。

表格读取或条件错误返回 HTTP 400 和业务码 `8601`，证据失效返回 HTTP 409 和 `8602`，其他无效分析参数返回 HTTP 400 和 `8603`。无权访问的库、不可查询的表格按不存在处理。
