# 知识库协作与公开阅读

## 配置与使用

Flyway V26 创建组织、资源授权、广场和分享记录。平台接口需要 Bearer 会话及 `collaboration:use`，发布广场和签发链接还需 `collaboration:publish`。超级管理员可在账号权限中关闭相应能力。账号被停用或库主失去协作权限后，其他成员无法继续经协作入口使用该库。关闭发布权限还会停止广场展示和分享访问。取消账号限制会恢复仍然有效的授权。

1. 在工作区的协作页面进入“组织与成员”，创建组织、部门或用户组，输入已注册账号的完整用户名添加成员。组织创建者可以调整成员和分组，同一人在一个组织内只有一个部门，可以加入多个用户组。
2. 在“协作库”打开自己的知识库，到“协作者”按账号、组织、部门或用户组授权。同一对象再次保存会替换该授权。多条授权同时生效时取最高级别。移出成员、删除分组或解散组织后，该途径带来的权限立即消失。
3. 在“协作文档”查看、检索和维护有权限的文档。所有者可点“权限”设为受限，并单独维护白名单。受限文档默认只有所有者可见，白名单中的成员还必须拥有库级授权，两层角色取较低级。恢复继承时清空文档白名单。
4. 在“广场与分享”选择可见范围，访客从 `/explore` 浏览。登录后可收藏、订阅、查看更新、申请只读或编辑角色。协作管理员在“访问审批”同意后立即授权。订阅为站内更新提示，基于发布时间、库修改时间、公开文档的最近索引发布时间和上次标记已读时间判断。
5. 只读链接可设置独立口令、截止时间和最多成功访问次数。生成后立即复制，密钥只显示一次。建议通过其他渠道传递口令。将知识库从广场下架不会撤销链接，需要在链接列表单独撤销。

| 库级角色 | 角色允许的操作 |
| --- | --- |
| 所有者 4 | 原有库管理、协作授权、文档白名单、广场发布和链接管理 |
| 管理员 3 | 编辑、审批申请、调整低于管理员级别的协作者 |
| 编辑 2 | 读取、上传、重建索引、移除文档引用 |
| 只读 1 | 可见文档列表、已发布切片、授权范围检索 |

上述操作还受平台账号权限限制。协作不授予原文件下载权，也不改变原库、文件或应用的所有权。应用采用独立的逐库授权，文档白名单仅作用于协作、广场和分享渠道，不能用来收窄已有应用的授权。敏感资料请使用未授权给外部应用的独立知识库。上传、重建和移除引用会实际修改所有者的知识库，使用库主存储和索引资源。请勿将敏感文档直接上传到已公开或发放链接的库中，后续加入的未受限文档在索引发布后也可被分享渠道读取。

## 接口

平台前缀 `/api/collaboration`。GET 列表统一用 `page` 和 `size`，默认 1、20，单页最多 100 条。删除用查询参数，上传用 multipart，其余提交用 JSON。完整字段可从 `/v3/api-docs/platform` 导入。

| 操作 | 参数要点 |
| --- | --- |
| GET / POST / PUT / DELETE `/teams` | 查询按名称过滤，创建提供 name，修改和解散提供 teamId |
| GET / POST / PUT / DELETE `/units` | teamId、unitId，创建时指定 kind 为 DEPARTMENT 或 GROUP |
| GET / POST / DELETE `/members` | teamId、可选 unitId，添加用 username，移除用 accountId，省略 unitId 表示整个组织 |
| GET `/libraries` | name、knowledgeBaseId 可选，只列本人拥有或获准访问的库 |
| GET / POST / DELETE `/documents` | knowledgeBaseId，列表可按 name 筛选，上传传 file，移除指定 documentId |
| GET `/chunks` 与 POST `/documents/reindex` | knowledgeBaseId、documentId |
| POST `/search` | knowledgeBaseId、question、可选 topK 1 到 20，返回命中数组 |
| GET / PUT / DELETE `/grants` | knowledgeBaseId、可选 documentId，授权传 accessLevel 和 username、teamId、unitId 三选一，收回传 grantId |
| PUT `/visibility` | knowledgeBaseId、documentId、restricted |
| PUT `/publication` | knowledgeBaseId、description、visibility。PRIVATE 仅协作，LISTED 可发现并申请，PUBLIC 允许阅读未受限正文 |
| GET `/catalog` 与 PUT `/follow` | name、filter 可选 ALL、FAVORITE、SUBSCRIBED、UNREAD。修改时指定 knowledgeBaseId 和 favorite、subscribed 或 markRead |
| GET / POST `/requests` | 查询本人申请，带 knowledgeBaseId 时查询库内审批记录。提交时传 knowledgeBaseId、requestedLevel 和 note |
| POST `/requests/review` | requestId、approve |
| GET / POST / DELETE `/links` | knowledgeBaseId，创建时传 expiresAt、maxViews 和可选 password。撤销用 linkId |

检索按调用账号计量日用量和实际召回并发。服务端在合并库默认筛选后与全部可见文档求交，再按调用账号和生效范围读取缓存。空交集直接返回空结果。返回前二次校验授权，避免推理过程中发生撤权时继续返回受限切片。

## 匿名阅读

`GET /api/public/libraries` 仅列出 LISTED 和 PUBLIC。`POST /api/public/library-content` 接受下列三种互斥凭据之一。可以追加 `name` 搜索文件名或正文，也可传 `page`、`size`。详情不包含存储位置、账号、原件或下载地址。仅返回有效期内、当前向量配置匹配、已发布且未禁用的非受限切片。

| 访问方式 | 请求体字段 |
| --- | --- |
| 阅读 PUBLIC 知识库 | knowledgeBaseId |
| 打开链接 | key、可选 password |
| 继续翻页 | ticket |

推荐链接格式 `/share#key=...`，兼容 `/share?key=...`。片段不会随首次页面请求进入服务器访问日志。密钥和阅读凭据均为 32 字节随机数的 URL 安全编码，数据库只存摘要，口令单独哈希。分享有效期最长一年，最多访问 1 到 100000 次，口令至少 6 字符且不超过 72 个 UTF-8 字节。错误的非空口令连续达到五次会暂停一分钟。成功打开才原子扣一次访问次数，此后使用返回的 ticket 翻页不重复扣次，凭据有效期最多十分钟且不晚于原链接截止时间。撤销链接同时使所有阅读凭据失效。

业务码 8501 参数错误，8502 资源不可见，8503 角色不足，8504 状态冲突，8505 链接或阅读凭据失效，8506 口令错误，8507 暂停尝试。
