# 数据源同步与原文预览

## 连接配置

默认不允许任何出站来源。在 Spring Boot 的外部配置中设置精确主机名单，或按平台账号配置固定目标的只读连接。公开来源可通过环境变量 `JARVIS_KNOWLEDGE_SOURCES_ALLOWEDHOSTS` 设置逗号分隔的主机名。若服务使用 `SPRING_CONFIG_ADDITIONAL_LOCATION`，可在受保护的配置文件中采用以下结构。示例中的账号标识和主机需要换成部署环境的实际值。

```yaml
jarvis:
  knowledge:
    sources:
      allowed-hosts:
        - docs.example.org
        - codeload.github.com
      poll-interval: 3s
      connections:
        manuals:
          owner-account-id: "00000000-0000-0000-0000-000000000001"
          source-type: WEBDAV
          url: "https://dav.example.org/team/manuals/"
          username: "reader"
          password: "${JARVIS_DAV_PASSWORD}"
        handbook:
          owner-account-id: "00000000-0000-0000-0000-000000000001"
          source-type: GIT
          url: "https://git.example.org/team/docs/-/archive/main/docs-main.zip"
          bearer-token: "${JARVIS_GIT_TOKEN}"
        reports:
          owner-account-id: "00000000-0000-0000-0000-000000000001"
          source-type: S3
          url: "https://s3.us-east-1.amazonaws.com/example-bucket"
          region: us-east-1
          prefix: "reports/"
          access-key: "${JARVIS_REPORTS_ACCESS_KEY}"
          secret-key: "${JARVIS_REPORTS_SECRET_KEY}"
```

- `WEB` 读取一份静态 HTML 正文，优先使用 `article` 或 `main`，移除脚本、导航和表单，保存为 Markdown。也可使用受支持的文档直链。需要 JavaScript 或网页登录的页面无法直接提取。
- `GIT` 读取 GitHub、GitLab 等导出的分支 ZIP 直链。例如 `https://codeload.github.com/组织/仓库/zip/refs/heads/main`。按仓库内路径识别文件，跳过隐藏文件和不支持的格式。不会执行仓库中的程序或 Git 钩子。
- `WEBDAV` 从以 `/` 结尾的固定目录起递归读取。服务端需允许 `PROPFIND Depth: 1` 和 `GET`。公开 URL 和固定别名均可用。
- `S3` 使用独立连接别名、路径式桶地址、区域及 AWS SigV4 只读密钥。只需对指定前缀授予列出和读取对象的权限。不会复用知识库自身的对象存储凭据。

公开地址仅允许精确白名单域名、HTTPS 默认端口。服务端别名允许固定 HTTPS 端口，关联账号只能选择别名，不能改变其目标或取得凭据。连接前验证全部解析地址，拒绝内网、环回、链路本地等地址，并在同一次解析结果上建立 TLS 连接。所有来源拒绝重定向、URL 用户信息、查询串、片段及路径穿越。禁止把密钥放入路径中，私有数据用单独的服务端凭据和固定连接。WebDAV 仅接受同一来源且位于配置目录下的文件。生产环境建议在网络出口进一步限制目的地址。

## 操作和状态

在“数据源”页添加来源，默认导入文件库，也可选择目标知识库。在知识库内部添加时会自动引用至该库。首次提交立即排队，间隔 `0` 表示仅手动，定时同步间隔为 5 至 43200 分钟。设置里可以调整名称和频率。更换远端目标时移除原配置再添加。

调度任务使用数据库行锁和 10 分钟租约，网络读取在事务外进行，文件、版本、引用和成功状态在同一事务中写入。重复运行时按账号、来源位置及远端相对路径复用文件，内容摘要相同则跳过，有变化则创建新版本并按文件版本机制重新索引所有引用。不同远端路径即使当前内容相同，也保留各自的版本历史。远端删除或停止同步不会删除已导入的内容。

单批最多 100 个非空文件、32 MiB，单文件同时受上传大小限制。Git 归档最多 10000 个条目、展开 64 MiB。S3 和 WebDAV 的单次目录响应上限为 2 MiB，每批最多 130 次请求，超过 3 分钟不再开始新请求。请求失败或内容无效时查看来源最近结果，排除原因后点击“立即同步”。导入完成后，文档索引仍由原来的异步任务处理。

平台接口统一使用账号 Bearer 令牌。Swagger 可通过 `/v3/api-docs/platform` 导入。

| 方法和路径 | 用途 |
| --- | --- |
| `GET /api/data-sources/options` | 当前账号可选主机名和连接 |
| `GET /api/data-sources` | 按 `knowledgeBaseId`、`page`、`size` 查询状态 |
| `POST /api/data-sources` | 创建并首次排队，HTTP 201 |
| `PUT /api/data-sources` | 修改 `sourceId` 对应的名称和同步间隔 |
| `POST /api/data-sources/sync` | JSON 提交 `sourceId`，HTTP 202 |
| `DELETE /api/data-sources` | 查询参数 `sourceId`，保留原文件 |
| `GET /api/files/preview/word` | 查询参数 `fileId`，读取正文块和标题级别 |
| `POST /api/files/preview/spreadsheet` | 原始表格查询、筛选、统计及定位 |

## 原文预览和 Excel 检索

文件库、文档详情和检索结果可直接预览。PDF 按页显示，Markdown 支持目录、代码块和表格，Word 以段落及表格文字显示。Markdown 禁止内联 HTML 和远端图片，PDF 不渲染可交互注释。前端部署时保留 `dist/pdfjs` 资源目录，PDF.js 按需读取字体、字符映射和解码器。扫描件和图片的检索命中可在识别文本中查看，未记录像素坐标。[OCR 部署说明](ocr/README.md)。

Excel 查询支持原表列字母和首个非空行的唯一文字表头。列字母优先，重复表头或超长表头请使用列字母。筛选后按原始行号排序返回，保留表头行，跳过整行空白。`locateRow` 指定实际行所在页，`rows` 为分页结果。

```json
{
  "fileId": "00000000-0000-0000-0000-000000000002",
  "sheetName": "销售",
  "columns": ["地区", "含税金额"],
  "filters": [
    {"column": "地区", "operator": "CONTAINS", "value": "上海"},
    {"column": "含税金额", "operator": "GTE", "value": "100"},
    {"column": "日期", "operator": "DATE_FROM", "value": "2026-01-01"}
  ],
  "sumColumn": "含税金额",
  "page": 1,
  "size": 20
}
```

最多投影 64 列，最多 8 个条件同时生效。`CONTAINS`、`EQUALS` 比较显示值并忽略大小写，保留格式化的前导零。`EMPTY`、`NOT_EMPTY` 判空。`GT`、`GTE`、`LT`、`LTE` 比较实际数值。`DATE_FROM`、`DATE_TO`、`DATE_EQUALS` 按 Excel 日期单元格的自然日比较，输入 `yyyy-MM-dd`，上下界均含当天。文本日期可以按显示值匹配。

合计和数值个数覆盖所选工作表的全部匹配行，跳过日期和非数值。使用文件保存的公式结果，不执行上传的公式。表格读取上限为每张表 30 万个单元格、约 800 万字符。每次从当前文件版本查询，若命中来自旧版索引，原始位置可能变化。
