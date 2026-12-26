import { useEffect, useRef, useState } from 'react'
import { ArrowDownRight, ArrowUpRight, BookOpen, Braces, Check, ChevronDown, Copy, KeyRound, List, Terminal } from 'lucide-react'
import { apiBasePath, apiErrors, apiGroups, catalogEndpoint, formatRequest, formatResponse, type ApiEndpoint, type ApiField } from './apiDocumentation'
import './ApiDocumentation.css'

const guideLinks = [
  { id: 'overview', title: '接口概览' },
  { id: 'authentication', title: '身份验证' },
  { id: 'quickstart', title: '快速开始' },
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

function FieldTable({ fields, request = false }: { fields: ApiField[]; request?: boolean }) {
  return (
    <div className="api-docs-table-scroll">
      <table className="api-docs-table">
        <thead><tr><th scope="col">字段</th><th scope="col">类型</th><th scope="col">说明</th></tr></thead>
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

function EndpointReference({ endpoint }: { endpoint: ApiEndpoint }) {
  const fieldTitle = endpoint.form ? '表单字段' : endpoint.body ? '请求体字段' : '查询参数'
  return (
    <article className="api-docs-endpoint" id={endpoint.id}>
      <header>
        <h3>{endpoint.title}</h3>
        <span className={`api-docs-method api-docs-method--${endpoint.method.toLowerCase()}`}>{endpoint.method}</span>
        <code>{apiBasePath}{endpoint.suffix}</code>
      </header>
      <p>{endpoint.description}</p>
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
  const [activeSection, setActiveSection] = useState(() => window.location.hash.slice(1) || 'overview')

  useEffect(() => {
    const content = docs.current
    if (!content) return
    const sections = Array.from(content.querySelectorAll<HTMLElement>(
      ':is(.api-docs-hero, .api-docs-guide, .api-docs-group, .api-docs-endpoint)[id]',
    ))
    if (sections.length === 0) return
    let frame: number | null = null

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
      if (frame !== null) window.cancelAnimationFrame(frame)
    }
  }, [])

  return (
    <section ref={docs} className="api-docs" aria-labelledby="api-docs-title">
      <header className="api-docs-hero" id="overview">
        <div className="api-docs-hero-copy">
          <span className="api-docs-version">Open API v1</span>
          <h1 id="api-docs-title">接口文档</h1>
          <p>从你的服务创建和管理知识库、上传文档，并检索可追溯到原文的切片。</p>
          <div className="api-docs-actions">
            <a className="api-docs-button api-docs-button--primary" href="#quickstart">快速开始<ArrowDownRight size={17} aria-hidden="true" /></a>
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
            <p>启用的应用可以创建知识库，也可以查询、检索、修改或删除已授权且开启对外访问的知识库，并上传或删除其中的文档。这些权限也适用于已有应用及其现存绑定。</p>
          </section>

          <section className="api-docs-guide" id="quickstart" aria-labelledby="quickstart-title">
            <header className="api-docs-section-title">
              <span><Terminal size={19} aria-hidden="true" /></span>
              <div><h2 id="quickstart-title">快速开始</h2><p>下面的 Bash 示例使用环境变量读取服务地址和凭据。</p></div>
            </header>
            <ol className="api-docs-steps">
              <li><strong>配置应用凭据</strong><p>在工作台创建应用、复制 App ID 和 AppKey，并为应用绑定需要访问的知识库。将示例地址和 App ID 替换为实际值。</p>
                <CopyableCode value={environmentExample} language="Bash" label="凭据环境变量示例" /></li>
              <li><strong>获取知识库标识</strong><p>从 <code>data.records[].id</code> 取得知识库标识。也可以调用<a href="#knowledge-bases-create">创建知识库</a>，新知识库会授予当前应用。</p>
                <CopyableCode value={formatRequest(catalogEndpoint)} language="cURL · Bash" label="首次查询知识库示例" /></li>
              <li><strong>准备文档并检索</strong><p><a href="#documents-upload">上传文档</a>后，通过<a href="#documents-detail">文档详情</a>查询状态。等到 <code>READY</code> 后，使用知识库标识<a href="#search-knowledge-base">发起检索</a>。</p></li>
            </ol>
          </section>

          {apiGroups.map(group => (
            <section className="api-docs-group" id={group.id} key={group.id} aria-labelledby={`${group.id}-heading`}>
              <header><h2 id={`${group.id}-heading`}>{group.title}</h2><p>{group.description}</p></header>
              {group.endpoints.map(endpoint => <EndpointReference key={endpoint.id} endpoint={endpoint} />)}
            </section>
          ))}

          <section className="api-docs-guide" id="errors" aria-labelledby="api-errors-title">
            <header className="api-docs-section-title">
              <span><Braces size={19} aria-hidden="true" /></span>
              <div><h2 id="api-errors-title">响应与错误</h2><p>请同时检查 HTTP 状态和响应中的业务码。</p></div>
            </header>
            <p>响应包含 <code>data</code>、<code>code</code> 和 <code>message</code>。创建或上传成功时 HTTP 状态为 <code>201</code>，其余成功请求为 <code>200</code>，成功业务码均为 <code>200</code>。失败时 <code>data</code> 为 <code>null</code>，<code>message</code> 用于显示错误详情。</p>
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
