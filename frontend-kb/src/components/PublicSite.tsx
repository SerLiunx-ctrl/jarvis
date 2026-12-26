import type { ReactNode } from 'react'
import { ArrowRight, BookOpen, CodeXml, KeyRound, Layers3, LibraryBig, ListTree, Search } from 'lucide-react'
import { RouteLink } from '../navigation'
import type { Navigate } from '../navigation'
import { ApiDocumentationPanel } from './ApiDocumentationPanel'
import './PublicSite.css'

type PublicSiteProps = {
  page: 'home' | 'docs'
  signedIn: boolean
  appearanceControl: ReactNode
  navigate: Navigate
}

const guides = [
  { href: '/docs#quickstart', icon: BookOpen, title: '快速接入', description: '了解请求结构并发送第一个开放接口请求。' },
  { href: '/docs#authentication', icon: KeyRound, title: '应用鉴权', description: '配置应用凭据，限定可访问的知识库。' },
  { href: '/docs#search', icon: Search, title: '知识库检索', description: '发送自然语言问题，获取相关切片与原文来源。' },
] as const

export function PublicSite({ page, signedIn, appearanceControl, navigate }: PublicSiteProps) {
  const workspace = signedIn ? '/workspace' : '/login?next=%2Fworkspace'

  return <div className="public-site">
    <header className="public-header">
      <div className="public-header-inner public-container">
        <RouteLink className="public-brand" href="/" navigate={navigate} aria-label="Jarvis 知识库首页">
          <span className="public-brand-icon"><Layers3 size={20} strokeWidth={2.15} aria-hidden="true" /></span>
          <span>Jarvis</span>
        </RouteLink>
        <nav className="public-nav" aria-label="公共导航">
          <RouteLink href="/" navigate={navigate} aria-current={page === 'home' ? 'page' : undefined}>首页</RouteLink>
          <RouteLink href="/docs" navigate={navigate} aria-current={page === 'docs' ? 'page' : undefined}>接口文档</RouteLink>
        </nav>
        <div className="public-header-actions">
          {appearanceControl}
          {signedIn ? <RouteLink className="button primary public-header-cta" href="/workspace" navigate={navigate}>进入工作台</RouteLink>
            : <><RouteLink className="public-login" href="/login" navigate={navigate}>登录</RouteLink>
              <RouteLink className="button primary public-header-cta" href="/register" navigate={navigate}>注册</RouteLink></>}
        </div>
      </div>
    </header>

    {page === 'docs' ? <main className="public-container public-docs"><ApiDocumentationPanel /></main>
      : <main className="public-container public-home">
        <section className="plaza-hero" aria-labelledby="plaza-title">
          <div className="plaza-copy">
            <h1 id="plaza-title">知识库广场</h1>
            <p>把文档整理成可检索的知识。浏览开放接口文档，或登录工作台管理自己的知识库、文档和应用。</p>
            <div className="plaza-actions">
              <RouteLink className="button primary" href="/docs" navigate={navigate}>查看接口文档 <ArrowRight size={18} aria-hidden="true" /></RouteLink>
              <RouteLink className="button secondary" href={workspace} navigate={navigate}><LibraryBig size={17} aria-hidden="true" />进入工作台</RouteLink>
            </div>
          </div>
          <section className="plaza-api" aria-labelledby="plaza-apis">
            <div className="plaza-api-heading">
              <span className="plaza-api-icon"><CodeXml size={22} aria-hidden="true" /></span>
              <div><h2 id="plaza-apis">开放接口</h2><code>/api/open/v1</code></div>
            </div>
            <RouteLink className="plaza-endpoint" href="/docs#knowledge-bases" navigate={navigate}>
              <ListTree size={17} aria-hidden="true" /><span>知识库目录</span><code>GET</code><ArrowRight size={15} aria-hidden="true" />
            </RouteLink>
            <RouteLink className="plaza-endpoint" href="/docs#search" navigate={navigate}>
              <Search size={17} aria-hidden="true" /><span>语义检索</span><code>POST</code><ArrowRight size={15} aria-hidden="true" />
            </RouteLink>
          </section>
        </section>

        <section className="plaza-start" aria-labelledby="plaza-start-title">
          <h2 id="plaza-start-title">接入指南</h2>
          <div className="plaza-guides">{guides.map(({ href, icon: Icon, title, description }) =>
            <RouteLink key={href} className="plaza-guide" href={href} navigate={navigate}>
              <span className="plaza-guide-icon"><Icon size={20} aria-hidden="true" /></span>
              <span><strong>{title}</strong><small>{description}</small></span>
              <ArrowRight size={17} aria-hidden="true" className="plaza-guide-arrow" />
            </RouteLink>)}</div>
        </section>
      </main>}

    <footer className="public-footer public-container">Jarvis 知识库</footer>
  </div>
}
