import { useEffect, useState } from 'react'
import { request, type EmbeddingProvider, type PageResult } from '../api'
import { message, useCan } from '../access'

export const kinds = { CHAT: '对话', EMBEDDING: '向量', RERANK: '重排', VISION: '图像理解', OCR: '文字识别' }
export type ModelKind = keyof typeof kinds
export type Choice = { id: string; provider: EmbeddingProvider; name: string; dimensions: number | null; kind: ModelKind }

export function useModelChoices(token: string) {
  const [list, setList] = useState<Choice[]>([])
  const [error, setError] = useState('')
  const allowed = useCan()('kb:list')
  useEffect(() => {
    let live = true
    if (!allowed) return
    async function load() {
      const result: Choice[] = []
      for (let page = 1; live; page++) {
        const data = await request<PageResult<Choice>>('/models', { token, query: { page, size: 100 } })
        result.push(...data.records)
        if (result.length >= data.total || !data.records.length) break
      }
      if (live) { setList(result); setError('') }
    }
    void load().catch(error => { if (live) setError(message(error)) })
    return () => { live = false }
  }, [token, allowed])
  return { list: allowed ? list : [], error }
}

export function EmbeddingChoice({ token, provider, model, dimensions, onPick }: {
  token: string; provider: string; model: string; dimensions: string; onPick: (value: Choice) => void
}) {
  const { list, error } = useModelChoices(token)
  const values = list.filter(value => value.kind === 'EMBEDDING')
  const selected = values.find(v => v.provider === provider && v.name === model && String(v.dimensions) === dimensions)
  if (error) return <p className="form-error">模型目录加载失败，{error}</p>
  if (!values.length) return null
  return <label style={{ gridColumn: '1 / -1' }}>模型中心
    <select value={selected?.id ?? ''} onChange={e => {
      const choice = values.find(v => v.id === e.target.value)
      if (choice) onPick(choice)
    }}>
      <option value="" disabled>从已启用的向量模型中选择，或手动填写下方参数</option>
      {values.map(v => <option value={v.id} key={v.id}>{v.name} · {v.dimensions} 维 · {v.provider}</option>)}
    </select>
  </label>
}
