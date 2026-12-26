# OCR 部署与验证

OCR 仅用于 PNG、JPEG 以及没有可提取文字的 PDF 页面。带文本层的 PDF 沿用 PDFBox。混合 PDF 逐页处理，检索命中保留原页码。识别按页在索引任务中运行，网页预览和下载不触发 OCR。默认关闭，图片能上传预览，但索引失败会提示启用 OCR。启用后对失败文档执行“重试”即可。

## 独立容器

在项目根目录构建中英文镜像，启动后端前设置以下变量。

```powershell
docker build -t jarvis-ocr:local knowledge-base/ocr
docker run --rm --network=none jarvis-ocr:local --list-langs
$env:JARVIS_KNOWLEDGE_OCR_ENABLED = 'true'
$env:JARVIS_KNOWLEDGE_OCR_DOCKERIMAGE = 'jarvis-ocr:local'
```

也可在 Spring 外部配置设置 `jarvis.knowledge.ocr.enabled=true` 和 `jarvis.knowledge.ocr.docker-image=jarvis-ocr:local`。运行账号需要本机 Docker CLI 和创建容器的权限。请仅让可信后端运行账号访问 Docker 守护进程。每个页面启动一个禁网、只读、非 root 容器，经标准输入输出传递图片和文字，无宿主机文件挂载。限制容器内存 512 MB、进程数 64，镜像内另设 65 秒硬超时。

## 本机引擎

也可在应用运行环境安装 Tesseract、简体中文和英文语言包，使用 `tesseract --list-langs` 确认 `chi_sim` 和 `eng`。启用 OCR，保持 `docker-image` 为空。默认从 PATH 查找 `tesseract`，也可通过 `jarvis.knowledge.ocr.executable` 配置可执行文件的绝对路径。Linux 容器镜像可直接安装 `tesseract-ocr`、`tesseract-ocr-chi-sim` 和 `tesseract-ocr-eng`，避免给应用容器分配 Docker 权限。

| 配置项，前缀 `jarvis.knowledge.ocr.` | 默认值 | 用途 |
| --- | --- | --- |
| `enabled` | `false` | 启用图片和 PDF 无文字页面识别 |
| `languages` | `chi_sim+eng` | 本地已安装的语言，用加号分隔 |
| `max-pages` | `50` | 每份 PDF 尝试识别的页数上限 |
| `timeout-seconds` | `30` | 每次调用的最长秒数，允许 1 至 60 |
| `executable` | `tesseract` | 本机可执行文件 |
| `docker-image` | 空 | 指定镜像时使用容器模式 |

PDF 页面以 200 DPI 转成灰度图，单张图最多 1600 万像素、最长边 20000 像素，单页识别输出不超过 1 MiB。图像过大、引擎缺失、超时或整份文档无可识别内容时，索引会记录中文错误。含少量文本层和大量扫描图片的同一页优先提取现有文本层。OCR 不还原原图布局或表格计算关系。

## 验证

使用 JDK 25、Docker 和含简体中文字体的系统运行以下测试。测试生成 PNG、JPEG 和两页 PDF，并断言中英文识别结果及原始页码。

```powershell
$env:JARVIS_TEST_OCR_IMAGE = 'jarvis-ocr:local'
mvn -q -pl knowledge-base -am '-Dtest=KnowledgeOcrTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
```
