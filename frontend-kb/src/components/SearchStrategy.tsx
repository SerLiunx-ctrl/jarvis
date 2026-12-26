import { useEffect, useState } from 'react'
import { Save } from 'lucide-react'
import { cleanFilters, FilterFields, LibraryPicker, reason, StrategyFields } from './SearchControls'
import { searchApi, type Settings, type SearchPageProps } from './searchApi'

export function SearchStrategy({ token, initialKnowledgeBaseId }: SearchPageProps) {
  const [selection, setIds] = useState<string[]>([])
  const ids = initialKnowledgeBaseId ? [initialKnowledgeBaseId] : selection
  return <section className="sl-layout" aria-label="知识库检索策略">
    <aside className="sl-stack">
      {!initialKnowledgeBaseId && <div className="sl-card"><LibraryPicker token={token} value={ids} onChange={setIds} single/></div>}
      <div className="sl-card">
        <h3>参数如何生效</h3>
        <p>单次检索可以覆盖这里的配置。清空某个参数，可让该项继承服务端全局设置。</p>
        <small>混合检索结合向量、正文和标题。仅关键词模式无需调用向量服务。加权 RRF 按各路名次融合，本地相关性还会考虑查询词覆盖率和向量相似度。</small>
      </div>
    </aside>
    {ids[0] ? <StrategyEditor key={ids[0]} token={token} id={ids[0]} />
      : <div className="sl-card">请选择知识库。</div>}
  </section>
}

function StrategyEditor({ token, id }: { token: string; id: string }) {
  const [settings, setSettings] = useState<Settings>()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  useEffect(() => {
    let live = true
    void searchApi.settings(token, id).then(data => { if (live) setSettings(data) })
      .catch(err => { if (live) setError(reason(err)) })
    return () => { live = false }
  }, [token, id])
  async function save(reset = false) {
    if (busy || !settings) return
    setBusy(true)
    setError('')
    setNotice('')
    try {
      setSettings(await searchApi.saveSettings(token, reset ? { knowledgeBaseId: id } :
        { ...settings, filters: cleanFilters(settings.filters) }))
      setNotice(reset ? '已恢复全局默认值' : '已保存检索策略')
    } catch (err) { setError(reason(err)) }
    finally { setBusy(false) }
  }
  return <form className="sl-stack" onSubmit={e => { e.preventDefault(); void save() }} onChange={() => setNotice('')}>
    {!settings ? <div className="sl-card">{error ? <p role="alert">{error}</p> : '读取配置中…'}</div> :
      <fieldset className="sl-card" disabled={busy} style={{ margin: 0 }}>
        <h2>默认检索参数</h2>
        <StrategyFields expanded value={settings.strategy}
          onChange={strategy => { setSettings({ ...settings, strategy }); setNotice('') }}/>
        <details><summary>默认筛选条件</summary>
          <FilterFields token={token} ids={[id]} value={settings.filters}
            onChange={filters => { setSettings({ ...settings, filters }); setNotice('') }}/>
        </details>
        {error && <p role="alert">{error}</p>}
        <div className="sl-spread">
          <button type="button" className="button secondary" onClick={() => {
            if (window.confirm('恢复为全局检索参数并清除该库默认筛选？')) void save(true)
          }}>恢复全局默认</button>
          <div className="sl-row"><span role="status" className="sl-success">{notice}</span>
            <button className="button primary" type="submit"><Save size={15}/>{busy ? '正在保存' : '保存策略'}</button></div>
        </div>
      </fieldset>}
  </form>
}
