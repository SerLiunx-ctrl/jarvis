import { useEffect, useRef, useState } from 'react'
import { ArrowDownRight, ArrowUpRight, BookOpen, Braces, Check, ChevronDown, Copy, KeyRound, List, Terminal } from 'lucide-react'
import { apiBasePath, apiPath, apiErrors, apiGroups, catalogEndpoint, formatRequest, formatResponse, type ApiEndpoint, type ApiField } from './apiDocumentation'
import { ApiConsole } from './ApiConsole'
import './ApiDocumentation.css'

const guideLinks = [
  { id: 'overview', title: '接口概览' },
  { id: 'authentication', title: '身份验证' },
  { id: 'quickstart', title: '快速开始' },
  { id: 'console', title: '在线调试台' },
  { id: 'versions', title: '版本与变更' },
  { id: 'sdk', title: 'SDK 示例' },
  { id: 'mcp', title: 'MCP 只读工具' },
  { id: 'webhooks', title: '事件订阅' },
]

const environmentExample = `export JARVIS_BASE_URL='https://jarvis.example.com'
export JARVIS_APP_ID='<应用管理中的 App ID>'
read -r -s -p 'AppKey: ' JARVIS_APP_KEY
export JARVIS_APP_KEY`

const errorExample = JSON.stringify({ data: null, code: 5002, message: '应用凭据无效' }, null, 2)

function CopyableCode({ value, language, label }: { value: string; language: string; label: string }) {
  const code = useRef<HTMLElement>(null)
  const [feedback, setFeedback] = useState<'idle' | 'copied' | 'manual'>('idle')

  async function copy() {
    try {
      await navigator.clipboard.writeText(value)
      setFeedback('copied')
    } catch {
      const selection = window.getSelection()
      if (selection && code.current) {
        const range = document.createRange()
        range.selectNodeContents(code.current)
        selection.removeAllRanges()
        selection.addRange(range)
      }
      setFeedback('manual')
    }
  }

  return (
    <div className="api-docs-code">
      <div className="api-docs-code-bar">
        <span>{language}</span>
        <button type="button" onClick={() => void copy()} aria-label={`复制${label}`}>
          {feedback === 'copied' ? <Check size={14} aria-hidden="true" /> : <Copy size={14} aria-hidden="true" />}
          <span aria-live="polite">{feedback === 'copied' ? '已复制' : feedback === 'manual' ? '已选中，手动复制' : '复制'}</span>
        </button>
      </div>
      <pre tabIndex={0} aria-label={label}><code ref={code}>{value}</code></pre>
    </div>
  )
}

function FieldTable({ fields, request = false, headings = ['字段', '类型', '说明'] }: {
  fields: ApiField[]; request?: boolean; headings?: string[]
}) {
  return (
    <div className="api-docs-table-scroll">
      <table className="api-docs-table">
        <thead><tr>{headings.map(title => <th scope="col" key={title}>{title}</th>)}</tr></thead>
        <tbody>{fields.map(field => (
          <tr key={field.name}>
            <th scope="row"><code>{field.name}</code></th>
            <td>{field.type}{request && field.required && <span className="api-docs-required">必填</span>}</td>
            <td>{field.description}</td>
          </tr>
        ))}</tbody>
      </table>
    </div>
  )
}

function DocsContents({ active }: { active: string }) {
  const contents = useRef<HTMLElement>(null)

  useEffect(() => {
    const nav = contents.current
    const current = nav?.querySelector('a[aria-current="location"]')
    if (!nav || !current) return

    const revealCurrent = () => {
      if (nav.clientHeight === 0) return
      const top = nav.getBoundingClientRect().top + nav.clientTop
      const bottom = top + nav.clientHeight
      const item = current.getBoundingClientRect()
      if (item.top < top) nav.scrollTop += item.top - top
      else if (item.bottom > bottom) nav.scrollTop += item.bottom - bottom
    }

    revealCurrent()
    const resize = new ResizeObserver(revealCurrent)
    resize.observe(nav)
    return () => resize.disconnect()
  }, [active])

  const link = (id: string, title: string) => (
    <a href={`#${id}`} aria-current={active === id ? 'location' : undefined}>{title}</a>
  )

  return (
    <nav ref={contents} className="api-docs-contents" aria-label="文档目录">
      <ul>
        {guideLinks.map(section => <li key={section.id}>{link(section.id, section.title)}</li>)}
      </ul>
      <span className="api-docs-contents-label">接口参考</span>
      <ul>
        {apiGroups.map(group => (
          <li key={group.id}>
            {link(group.id, group.title)}
            <ul>{group.endpoints.map(endpoint => <li key={endpoint.id}>{link(endpoint.id, endpoint.title)}</li>)}</ul>
          </li>
        ))}
        <li>{link('errors', '响应与错误')}</li>
      </ul>
    </nav>
  )
}

function EndpointReference({ endpoint, debug }: { endpoint: ApiEndpoint; debug:(item:ApiEndpoint)=>void }) {
  const fieldTitle = endpoint.form ? '表单字段' : endpoint.body ? '请求体字段' : '查询参数'
  return (
    <article className="api-docs-endpoint" id={endpoint.id}>
      <header>
        <h3>{endpoint.title}</h3>
        <span className={`api-docs-method api-docs-method--${endpoint.method.toLowerCase()}`}>{endpoint.method}</span>
        <code>{apiPath(endpoint)}</code>
        <a className="api-docs-button" href="#console" onClick={()=>debug(endpoint)}>在线调试</a>
      </header>
      <p>{endpoint.description}</p>
      <p>账号所需权限 <code>{endpoint.permission}</code></p>
      <div className="api-docs-endpoint-grid">
        <div>
          <h4>{fieldTitle}</h4>
          <FieldTable fields={endpoint.requestFields} request />
        </div>
        <div>
          <h4>请求示例</h4>
          <CopyableCode value={formatRequest(endpoint)} language="cURL · Bash" label={`${endpoint.title}请求示例`} />
        </div>
      </div>
      <details className="api-docs-response">
        <summary><span><Braces size={16} aria-hidden="true" />响应示例与字段</span><span>HTTP {endpoint.response.status}<ChevronDown size={15} aria-hidden="true" /></span></summary>
        <div className="api-docs-response-content">
          <CopyableCode value={formatResponse(endpoint)} language="JSON" label={`${endpoint.title}响应示例`} />
          {endpoint.responseFields.map(schema => (
            <div key={schema.name}>
              <h4>{schema.name}</h4>
              <FieldTable fields={schema.fields} />
            </div>
          ))}
          {endpoint.responseFields.length === 0 && <p>成功响应的 <code>data</code> 为 <code>null</code>。</p>}
        </div>
      </details>
    </article>
  )
}

export function ApiDocumentationPanel() {
  const docs = useRef<HTMLElement>(null)
  const [debugEndpoint,setDebugEndpoint] = useState<ApiEndpoint>(catalogEndpoint)
  const [activeSection, setActiveSection] = useState(() => window.location.hash.slice(1) || 'overview')

  useEffect(() => {
    const content = docs.current
    if (!content) return
    const sections = Array.from(content.querySelectorAll<HTMLElement>(
      ':is(.api-docs-hero, .api-docs-guide, .api-docs-group, .api-docs-endpoint)[id]',
    ))
    if (sections.length === 0) return
    let frame: number | null = null
    // 首次直达带锚点的地址时，浏览器可能在 React 挂载文档之前就尝试了定位。
    let anchorFrame = 0
    const anchor = sections.find(section => section.id === window.location.hash.slice(1))
    if (anchor) {
      anchorFrame = requestAnimationFrame(() => {
        anchorFrame = requestAnimationFrame(() => {
          if (window.scrollY === 0 && window.location.hash === '#' + anchor.id) {
            anchor.scrollIntoView({ behavior: 'instant', block: 'start' })
          }
        })
      })
    }

    const updateActiveSection = () => {
      frame = null
      const page = document.scrollingElement
      if (page && page.scrollTop + page.clientHeight >= page.scrollHeight - 1) {
        setActiveSection(sections[sections.length - 1].id)
        return
      }

      const readingLine = Number.parseFloat(getComputedStyle(sections[0]).scrollMarginTop) + 1
      let current = sections[0]
      for (const section of sections) {
        if (section.getBoundingClientRect().top > readingLine) break
        current = section
      }
      setActiveSection(current.id)
    }

    const scheduleUpdate = () => {
      if (frame === null) frame = window.requestAnimationFrame(updateActiveSection)
    }
    const resize = new ResizeObserver(scheduleUpdate)
    resize.observe(content)
    window.addEventListener('scroll', scheduleUpdate, { passive: true })
    window.addEventListener('resize', scheduleUpdate)
    window.addEventListener('hashchange', scheduleUpdate)
    scheduleUpdate()
    return () => {
      resize.disconnect()
      window.removeEventListener('scroll', scheduleUpdate)
      window.removeEventListener('resize', scheduleUpdate)
      window.removeEventListener('hashchange', scheduleUpdate)
      cancelAnimationFrame(anchorFrame)
      if (frame !== null) window.cancelAnimationFrame(frame)
    }
  }, [])

  return (
    <section ref={docs} className="api-docs" aria-labelledby="api-docs-title">
      <header className="api-docs-hero" id="overview">
        <div className="api-docs-hero-copy">
          <span className="api-docs-version">Open API v1</span>
          <h1 id="api-docs-title">接口文档</h1>
          <p>管理知识库与文档，检索并定位原文，查询和统计 Excel 表格。</p>
          <div className="api-docs-actions">
            <a className="api-docs-button api-docs-button--primary" href="#quickstart">快速开始<ArrowDownRight size={17} aria-hidden="true" /></a>
            <a className="api-docs-button" href="#console">在线调试台<Terminal size={16}/></a>
            <a className="api-docs-button" href="/v3/api-docs/open-api" target="_blank" rel="noreferrer" title="在新窗口打开 OpenAPI JSON">
              <Braces size={16} aria-hidden="true" />OpenAPI JSON<ArrowUpRight size={14} aria-hidden="true" />
            </a>
            <a className="api-docs-button" href="/swagger-ui/index.html" target="_blank" rel="noreferrer" title="在新窗口打开 Swagger UI">
              <BookOpen size={16} aria-hidden="true" />Swagger UI<ArrowUpRight size={14} aria-hidden="true" />
            </a>
          </div>
        </div>
        <div className="api-docs-hero-meta">
          <span>接口前缀</span>
          <code>{apiBasePath}</code>
        </div>
      </header>

      <div className="api-docs-layout">
        <aside className="api-docs-sidebar">
          <div className="api-docs-sidebar-title"><List size={16} aria-hidden="true" />文档目录</div>
          <DocsContents active={activeSection} />
        </aside>
        <details className="api-docs-mobile-nav">
          <summary><List size={16} aria-hidden="true" />文档目录<ChevronDown size={16} aria-hidden="true" /></summary>
          <DocsContents active={activeSection} />
        </details>
        <div className="api-docs-main">
          <section className="api-docs-guide" id="authentication" aria-labelledby="authentication-title">
            <header className="api-docs-section-title">
              <span><KeyRound size={19} aria-hidden="true" /></span>
              <div><h2 id="authentication-title">身份验证</h2><p>开放接口使用应用凭据进行服务端鉴权。每个请求同时提供以下两个 HTTPS 请求头。</p></div>
            </header>
            <FieldTable fields={[
              { name: 'X-App-Id', type: 'UUID', required: true, description: '从工作台的应用管理获取 App ID。' },
              { name: 'X-App-Key', type: '字符串', required: true, description: '应用创建或轮换密钥时显示的 AppKey。' },
            ]} request />
            <p className="api-docs-note">将 AppKey 存放在服务端。请用请求头传递，避免把它写入 URL、前端代码或日志。应用停用、密钥轮换与知识库授权变更会影响后续请求。</p>
            <p>管理员为账号开通具体接口，账号再给应用分配各知识库的权限。账号未开通所需接口时返回 403。已通过接口授权的请求若访问未绑定、已关闭、无相应操作权限或不存在的库，返回 404。</p>
            <p>新绑定默认勾选已开通的只读能力。上传与删除文档分别授权。重建索引、修改或删除知识库需要管理权限，应用建库需单独启用。</p>
            <p>应用限额和所属账号的共享限额均按 HTTP 调用计数，日额度在 UTC 零点重置。应用还与平台共享存储、检索次数及并发额度。可在「资源用量」查看账号配额，在「应用管理」查看近 32 天的调用。</p>
          </section>

          <section className="api-docs-guide" id="quickstart" aria-labelledby="quickstart-title">
            <header className="api-docs-section-title">
              <span><Terminal size={19} aria-hidden="true" /></span>
              <div><h2 id="quickstart-title">快速开始</h2><p>下面的 Bash 示例使用环境变量读取服务地址和凭据。</p></div>
            </header>
            <ol className="api-docs-steps">
              <li><strong>配置应用凭据</strong><p>请先联系管理员开通所需接口。在工作台创建应用、复制 App ID 和 AppKey，并为应用绑定需要访问的知识库。将示例地址和 App ID 替换为实际值。</p>
                <CopyableCode value={environmentExample} language="Bash" label="凭据环境变量示例" /></li>
              <li><strong>获取知识库标识</strong><p>从 <code>data.records[].id</code> 取得知识库标识。也可以调用<a href="#knowledge-bases-create">创建知识库</a>，新知识库会授予当前应用。</p>
                <CopyableCode value={formatRequest(catalogEndpoint)} language="cURL · Bash" label="首次查询知识库示例" /></li>
              <li><strong>准备文档并检索</strong><p><a href="#documents-upload">上传文档</a>后，通过<a href="#documents-detail">文档详情</a>查询状态。等到 <code>READY</code> 后，使用知识库标识<a href="#search-knowledge-base">发起检索</a>。</p></li>
            </ol>
          </section>

          <ApiConsole endpoint={debugEndpoint} select={setDebugEndpoint} Code={CopyableCode}/>

          <section className="api-docs-guide" id="versions">
            <header className="api-docs-section-title">
              <div><h2>版本与变更</h2><p>v1 · 2026 年 12 月 26 日</p></div>
            </header>
            <p>新增文档批量导入、变更游标和健康检查。应用控制支持来源网段、逐库文档范围、独立检索策略和附加密钥。仍在用的主密钥可继续使用。</p>
            <p>响应头 <code>X-API-Version</code> 指明当前版本。检索请使用 <code>knowledgeBaseIds</code>，沿用单库旧字段会收到 <code>X-Deprecated-Field</code> 提示，目前未设停用日期。</p>
            <p>认证后的请求返回 <code>X-Request-Id</code>。应用所有者可在「应用控制 → 调用追踪」查询近 32 天的请求。检索结果中的 <code>requestId</code> 也可以用于追踪。</p>
            <p>文档白名单约束检索、查看、表格、切片、文档写入目标、变更订阅和 MCP。应用新上传的文档自动加入自己的范围。文档受限的应用不能整体修改或删除知识库。</p>
          </section>
          <section className="api-docs-guide" id="sdk">
            <header className="api-docs-section-title">
              <span><Terminal size={19} aria-hidden="true" /></span>
              <div><h2>SDK 示例</h2><p>仓库 sdk 目录提供三种服务端客户端。先设置上方环境变量，再使用目标库 ID。</p></div>
            </header>
            <FieldTable headings={['能力','Python','TypeScript 与 Java']} fields={[
              {name:'列出知识库',type:'list_knowledge_bases',description:'listKnowledgeBases'},
              {name:'单次与批量检索',type:'search、batch',description:'search、batch'},
              {name:'读取原文上下文',type:'get_chunk_context',description:'getChunkContext'},
              {name:'查询 Excel 原表',type:'query_table',description:'queryTable'},
            ]}/>
            <CopyableCode value={`from jarvis import Jarvis
client = Jarvis.from_env()
hits = client.search(["<知识库 UUID>"], "如何配置通知？", topK=5)
for hit in hits["records"]:
    print(hit["fileName"], hit["content"])`} language="Python" label="Python 检索示例" />
            <CopyableCode value={`import { Jarvis } from './jarvis.ts'
const client = Jarvis.fromEnv()
const hits = await client.search({ knowledgeBaseIds: ['<知识库 UUID>'], question: '如何配置通知？' })
for (const hit of hits.records) console.log(hit.fileName, hit.content)`} language="TypeScript · Node.js" label="TypeScript 检索示例" />
            <CopyableCode value={`try (var client = Jarvis.fromEnv()) {
    var hits = client.search(List.of(UUID.fromString("<知识库 UUID>")), "如何配置通知？", 5);
    for (var hit : hits.get("records")) {
        System.out.println(hit.get("fileName").asString() + " " + hit.get("content").asString());
    }
}`} language="Java 25 · Jackson 3" label="Java 检索示例" />
          </section>

          <section className="api-docs-guide" id="mcp">
            <header className="api-docs-section-title">
              <span><Braces size={19} aria-hidden="true" /></span>
              <div><h2>MCP 只读工具</h2><p>账号须开通 <code>open:mcp</code> 及工具对应的接口。使用支持自定义请求头的 Streamable HTTP 客户端，连接 <code>/api/open/v1/mcp</code>。</p></div>
            </header>
            <p>每次调用都发送应用认证头。先发送 initialize 和 notifications/initialized，再调用 tools/list 发现工具。协议为 JSON-RPC 2.0，支持 2025-11-25、2025-06-18、2025-03-26。仅供服务端访问，拒绝浏览器 Origin，无需会话标识。</p>
            <FieldTable headings={['工具名', '用途', '参数']} fields={[
              { name: 'list_knowledge_bases', type: '列出知识库', description: '可选 page、size。' },
              { name: 'search_knowledge', type: '检索', description: 'knowledgeBaseIds、question，可选 topK。' },
              { name: 'list_documents', type: '文档列表', description: 'knowledgeBaseId，可选 page、size。' },
              { name: 'get_document', type: '文档详情', description: 'knowledgeBaseId、documentId。' },
              { name: 'get_chunk_context', type: '切片上下文', description: 'knowledgeBaseId、documentId、chunkId，可选 window。' },
            ]} />
            <CopyableCode value={JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'tools/call',
              params: { name: 'list_knowledge_bases', arguments: { page: 1, size: 20 } } }, null, 2)} language="JSON-RPC" label="MCP 调用示例" />
            <p>结果见 result.structuredContent 和 result.content。工具执行业务失败时 result.isError 为 true。建议为模型单独配置只读应用，检索内容仅用作引用资料。</p>
          </section>

          <section className="api-docs-guide" id="webhooks">
            <header className="api-docs-section-title">
              <span><KeyRound size={19} aria-hidden="true" /></span>
              <div><h2>事件订阅</h2><p>应用管理中选择订阅，填写管理员允许的 HTTPS 地址，复制一次性签名密钥。</p></div>
            </header>
            <p>账号须开通 <code>open:webhook</code>，只发送有文档查看权限的库事件。DOCUMENT_UPDATED 表示文档新增或更新，INDEX_COMPLETED 和 INDEX_FAILED 表示索引结果，REBUILD_COMPLETED 表示整库重建成功。请求体含 eventId、event、occurredAt、appId、knowledgeBaseId 与可为空的 documentId。</p>
            <p>使用签名密钥原字符串和 SHA-256 计算 HMAC。校验时间戳后用原始请求体验签，按 eventId 去重，成功处理后返回 2xx。失败后分别等待 10 秒、60 秒、5 分钟和 30 分钟重试，最多投递五次。</p>
            <CopyableCode value={`import hashlib, hmac, time

def verify(secret, headers, raw_body):
    stamp = headers.get("X-Jarvis-Timestamp", "")
    if not stamp.isdigit() or len(stamp) > 12 or abs(time.time() - int(stamp)) > 300:
        return False
    payload = stamp.encode() + b"." + raw_body
    signed = "sha256=" + hmac.new(secret.encode(), payload, hashlib.sha256).hexdigest()
    return hmac.compare_digest(signed, headers.get("X-Jarvis-Signature", ""))`} language="Python" label="Webhook 验签示例" />
          </section>

          {apiGroups.map(group => (
            <section className="api-docs-group" id={group.id} key={group.id} aria-labelledby={`${group.id}-heading`}>
              <header><h2 id={`${group.id}-heading`}>{group.title}</h2><p>{group.description}</p></header>
              {group.endpoints.map(endpoint => <EndpointReference key={endpoint.id} endpoint={endpoint} debug={setDebugEndpoint} />)}
            </section>
          ))}

          <section className="api-docs-guide" id="errors" aria-labelledby="api-errors-title">
            <header className="api-docs-section-title">
              <span><Braces size={19} aria-hidden="true" /></span>
              <div><h2 id="api-errors-title">响应与错误</h2><p>请同时检查 HTTP 状态和响应中的业务码。</p></div>
            </header>
            <p>REST 响应包含 <code>data</code>、<code>code</code> 和 <code>message</code>。创建或上传成功时 HTTP 状态为 201，提交重建为 202，其余成功请求为 200，成功业务码均为 200。失败时 <code>data</code> 为 <code>null</code>，<code>message</code> 用于显示错误详情。</p>
            <div className="api-docs-table-scroll">
              <table className="api-docs-table api-docs-error-table">
                <thead><tr><th scope="col">HTTP 状态</th><th scope="col">业务码</th><th scope="col">含义与处理方式</th></tr></thead>
                <tbody>{apiErrors.map(error => (
                  <tr key={error.code}><td>{error.status}</td><th scope="row"><code>{error.code}</code></th><td>{error.description}</td></tr>
                ))}</tbody>
              </table>
            </div>
            <CopyableCode value={errorExample} language="JSON · HTTP 401" label="应用凭据无效响应示例" />
          </section>
        </div>
      </div>
    </section>
  )
}
