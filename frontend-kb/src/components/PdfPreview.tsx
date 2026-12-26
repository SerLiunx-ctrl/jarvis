import { useEffect, useRef, useState } from 'react'
import { Document, Page, pdfjs } from 'react-pdf'
import worker from 'pdfjs-dist/build/pdf.worker.min.mjs?url'
import 'react-pdf/dist/Page/TextLayer.css'

pdfjs.GlobalWorkerOptions.workerSrc = worker
const loading = <p className="pv-loading">正在读取 PDF…</p>
const error = <p className="form-error" role="alert">无法渲染 PDF，请下载原文件查看。</p>
const resources = new URL(import.meta.env.BASE_URL + 'pdfjs/', window.location.href).href
const options = {
  isEvalSupported: false, maxImageSize: 32000000, cMapPacked: true,
  cMapUrl: resources + 'cmaps/', standardFontDataUrl: resources + 'standard_fonts/',
  wasmUrl: resources + 'wasm/', iccUrl: resources + 'iccs/',
}

export default function PdfPreview({ url, page, zoom, onTotal, onScan }: {
  url: string; page: number; zoom: number; onTotal: (count: number) => void
  onScan: (page: number) => void
}) {
  const host = useRef<HTMLDivElement>(null)
  const [width, setWidth] = useState(760)
  useEffect(() => {
    const observer = new ResizeObserver(([item]) => setWidth(Math.min(900, item.contentRect.width)))
    observer.observe(host.current!)
    return () => observer.disconnect()
  }, [])
  return <div ref={host}>
    <Document file={url} options={options} onLoadSuccess={({ numPages }) => onTotal(numPages)}
      loading={loading} error={error} onPassword={submit => submit(null)}>
      <Page pageNumber={page} width={width * zoom} devicePixelRatio={Math.min(window.devicePixelRatio, 1.5)}
        onGetTextSuccess={text => {
          if (!text.items.some(item => 'str' in item && item.str.trim())) onScan(page)
        }}
        renderAnnotationLayer={false} loading={loading} error={error}/>
    </Document>
  </div>
}
