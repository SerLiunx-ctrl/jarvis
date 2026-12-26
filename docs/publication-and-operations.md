# 文档发布、回收与知识库运维

## 控制新版本何时生效

知识库详情的「审核发布」可以按库开启审核。解析流水线的敏感处理选择「审核」时也会强制审核。开启普通审核只影响此后加入或替换的原件，已经送审的版本在关闭开关后仍需走完流程。更改敏感保护规则时的重新处理见[解析流水线](processing.md)。

1. 上传或替换后在草稿中核对原件。点击提交，再选择通过或填写原因驳回。审核由有权操作该库的账号完成，允许同一账号提交和审核。
2. 通过后索引任务进入队列。`APPROVED` 表示审核通过，只有索引完成并成功发布后新版切片才能检索。未开启审核的文档直接进入 `PUBLISHED`，索引完成与否仍以 `status`、`indexedAt` 和 `indexedVersion` 为准。
3. 待审或重建时，先前已经发布的兼容索引仍可参与检索。响应中的 `latestVersion` 指当前原件，`indexedVersion` 指命中切片的来源版本。`outdated` 标识有新版尚未生效。点击命中出处可核查当时版本。对外应用可以查看授权范围内的文档元数据和索引状态。
4. 归档会停止召回。重新开启将回到草稿，需要再次送审。每次操作均须使用刚读取的 `revision`，若提交期间原件或状态改变，刷新后重新决定。

平台会话通过 Bearer 访问以下固定路径。标识放在查询参数或 JSON 请求体中。列表支持 `page`、`size`。审批还需文档更新权限，通过时要有重建权限。

| 操作 | 接口 | 核心参数 |
| --- | --- | --- |
| 查询、更新策略 | GET、PUT `/api/workspace/publication` | `knowledgeBaseId`，更新时指定 `required` |
| 审核列表 | GET `/api/workspace/reviews` | `knowledgeBaseId`，可选 `q`、`state` |
| 审核操作 | POST `/api/workspace/reviews` | `knowledgeBaseId`、`documentId`、`revision`、`action`，驳回需 `note` |
| 核查历史原件 | GET `/api/workspace/original` | `knowledgeBaseId`、`documentId`、`version`，成功返回原件字节 |
| 队列优先级 | PUT `/api/workspace/priority` | `kind` 为 DOCUMENT 或 REBUILD，`id`、`priority` |
| 搜索资源 | GET `/api/workspace/find` | `q`，可按 `kind` 指定 LIBRARY、DOCUMENT、CHUNK、FILE 或 APPLICATION |
| 读取、更新偏好 | GET、PUT `/api/workspace/preferences` | 更新时提交 `retentionDays` 和 JSON 字符串 `layout`，保留其他布局字段 |

审核操作支持 `SUBMIT`、`APPROVE`、`REJECT`、`ARCHIVE` 和 `REOPEN`。账号间任务按上次领取时间轮转。同一账号、同类排队任务可调整到 -5 至 5，默认 0，每级相当于提前等待 5 分钟。已开始的任务不会被抢占。待审和归档文档在审核页查看。

## 工作区与回收站

- Ctrl / Command + K 按权限查找本人资源。工作页保留最近打开的最多 8 个页签，Alt + 左右方向键切换。刷新、进入管理端或退出会重置临时页签。
- 「概览」可自定义显示项目。库内文档和所有文档支持列排序、列宽、显隐、固定和调整顺序。布局跟随账号。列表筛选、数据排序和分页由服务端处理。
- 有回收权限时可移动整个库、单个库内引用或未被引用的原件。回收站保存原件和历史版本，仍占用相应存储额度。新移入项目默认保留 30 天，可改为 1 至 365 天，修改不影响已确定的过期时间。永久清除和已过期清理不可撤销。
- 批量恢复按原件、知识库、文档引用的顺序进行。任一冲突整批回滚。原件版本必须匹配，若有新版应重新引用。单引用恢复受当前库的审核、脱敏和拦截规则约束。受保护的库不能直接恢复历史人工切片。
- 整库恢复默认关闭应用访问。应用授权、协作分享、外部同步任务等外部关系需重新核对和配置。回收站不能代替备份。原有直接删除接口仍为永久操作，调用方需要可恢复删除时应显式调用回收接口。

对应接口为 `GET /api/workspace/trash`（按 `kind` 和 `q` 分页），`POST /api/workspace/trash`（`kind`、`ids`，DOCUMENT 另传 `knowledgeBaseId`），`POST /api/workspace/trash/resolve`（`entryIds`、`action` 为 RESTORE 或 PURGE）。每次 1 至 100 项。

## 存储和监控

- 「回收站 → 原件存储核查」检查当前账号本地和 S3 对象，覆盖当前原件、历史版本和回收站。`POST /api/workspace/storage/scan` 发起核查，`GET /api/workspace/storage/issues` 分页查看差异。单次最多核对 1000 个登记对象和约一万个存储对象，`limited=true` 表示仅部分覆盖。核查比对存在性与大小，无法检测同大小的损坏。
- 缺失和大小不符只报告。未登记、超过 24 小时且不属于上传预留的规范对象才会列为孤立。确认后 `POST /api/workspace/storage/clean` 提交检查记录 `id` 和 `objectId`，再次校验归属与引用，事务提交后清理。建议重新核查确认。存储不可用时保留上次结果。
- 超级管理员在「资源监控」查看近 5 分钟向量化速率、切片发布速率、排队数量、租约、向量索引、近 7 天热门库和缓存样本。缓存只抽取最多 500 个结果键的值长度。操作日志支持按筛选条件导出最多 10000 条 CSV。
- JSON 指标见 `GET /api/admin/knowledge/status`。Prometheus 文本见 `GET /api/admin/knowledge/prometheus`。[抓取配置](../scripts/monitoring/prometheus.yml)和 [Grafana 看板](../scripts/monitoring/knowledge-dashboard.json)按需部署，需提供有效的管理员会话文件并随会话到期轮换。在跨主机环境中应将抓取地址改为实际的受保护 HTTPS 地址。
- [离线备份与恢复演练](backup.md)包括默认脱敏和私有完整备份两种模式。演练写入新建隔离环境，生产切换需要部署方另行安排。
