import { memo } from 'react'
import Markdown from 'react-markdown'
import remarkGfm from 'remark-gfm'

export default memo(function MarkdownPreview({ text }: { text: string }) {
  return <article className="pv-paper">
    <Markdown skipHtml remarkPlugins={[remarkGfm]} components={{
      img: ({ alt }) => <span>〔图片 {alt}〕</span>,
      a: ({ href, children }) => href?.startsWith('https://') || href?.startsWith('http://')
        ? <a href={href} rel="noreferrer noopener" target="_blank">{children}</a> : <span>{children}</span>,
    }}>{text}</Markdown>
  </article>
})
