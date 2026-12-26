import { useEffect, useState } from 'react'
import { applicationApi, eventLabels, type Subscription, type WebhookEvent } from '../applicationApi'
import { ApiError, type ApplicationResponse } from '../api'
import { Modal } from './Dialogs'

export function ApplicationWebhookDialog({ token, app, onClose }: {
  token: string; app: ApplicationResponse; onClose: () => void
}) {
  const [settings, setSettings] = useState<Subscription>()
  const [url, setUrl] = useState('')
  const [events, setEvents] = useState<WebhookEvent[]>([])
  const [pending, setPending] = useState(false)
  const [secret, setSecret] = useState('')
  const [error, setError] = useState('')
  const [confirmation, setConfirmation] = useState<'save' | 'delete'>()

  useEffect(() => {
    let active = true
    void applicationApi.subscription(token, app.appId).then(data => {
      if (!active) return
      setSettings(data)
      setUrl(data.url ?? '')
      setEvents(data.events)
    }).catch(cause => {
      if (active) setError(cause instanceof ApiError ? cause.message : '加载订阅失败。')
    })
    return () => { active = false }
  }, [app.appId, token])

  async function save(action: 'save' | 'delete') {
    if (pending) return
    if (settings?.url && confirmation !== action) {
      setConfirmation(action)
      return
    }
    setPending(true)
    setError('')
    try {
      if (action === 'save') {
        const created = await applicationApi.subscribe(token, app.appId, url.trim(), events)
        setSecret(created.secret)
      } else {
        await applicationApi.unsubscribe(token, app.appId)
        onClose()
      }
    } catch (cause) {
      setError(cause instanceof ApiError ? cause.message : '更新订阅失败。')
    } finally {
      setPending(false)
    }
  }

  return (
    <Modal title="事件订阅" wide onClose={() => { if (!pending) onClose() }}>
      <h2 className="integration-confirm-copy">{app.name} · 事件订阅</h2>
      {error && <p className="integration-error integration-modal-message" role="alert">{error}</p>}
      {secret ? (
        <>
          <p className="modal-lead">请立即保存签名密钥。关闭后无法再次查看，使用它校验 X-Jarvis-Signature。</p>
          <dl className="integration-credentials"><div><dt>Webhook 签名密钥</dt><dd><code>{secret}</code></dd></div></dl>
          <div className="modal-actions"><button type="button" className="button primary" onClick={onClose}>完成</button></div>
        </>
      ) : settings ? (
        <form className="modal-form integration-form" onSubmit={e => { e.preventDefault(); void save('save') }} onChange={() => setConfirmation(undefined)}>
          <label>Webhook 回调地址
            <input type="url" required maxLength={2048} disabled={pending} value={url}
              placeholder="https://hooks.example.com/jarvis" onChange={e => setUrl(e.target.value)} />
          </label>
          <fieldset className="integration-bindings" disabled={pending}>
            <legend>订阅事件</legend>
            <p>仅发送已开放且授予查看文档权限的知识库事件。请使用管理员允许的 HTTPS 主机。</p>
            <div className="integration-permissions">
              {(Object.keys(eventLabels) as WebhookEvent[]).map(event => (
                <label className="integration-check" key={event}>
                  <input type="checkbox" checked={events.includes(event)} onChange={e => setEvents(e.target.checked
                    ? [...events, event] : events.filter(item => item !== event))} />{eventLabels[event]}
                </label>
              ))}
            </div>
            {settings.url && (
              <p>待投递 {settings.pending} 条 · 近 7 天成功 {settings.delivered} 条，失败 {settings.failed} 条
                {settings.lastAttemptAt && <> · 最近投递 {new Date(settings.lastAttemptAt).toLocaleString('zh-CN')}</>}</p>
            )}
          </fieldset>
          {confirmation && <p className="integration-error" role="alert">
            {confirmation === 'save' ? '替换订阅会重新签发密钥' : '取消后将停止发送事件'}，并清除旧订阅的待投递记录。请再次点击确认。
          </p>}
          <div className="modal-actions">
            {settings.url && <button type="button" disabled={pending} className="text-button integration-fail"
              onClick={() => void save('delete')}>{confirmation === 'delete' ? '确认取消' : '取消订阅'}</button>}
            <button type="button" className="button secondary" disabled={pending} onClick={onClose}>关闭</button>
            <button type="submit" className="button primary" disabled={pending || !events.length}>
              {confirmation === 'save' ? '确认替换' : settings.url ? '替换订阅' : '创建订阅'}
            </button>
          </div>
        </form>
      ) : !error && <p role="status">正在加载订阅…</p>}
    </Modal>
  )
}
