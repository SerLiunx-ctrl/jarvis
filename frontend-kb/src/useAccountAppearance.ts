import { useCallback, useEffect, useRef, useState } from 'react'
import { api } from './api'
import type { AccountAppearanceResponse } from './api'
import { useApplyAppearance, useGuestAppearance } from './components/Appearance'
import type { AppearanceSettings, AppearanceStatus } from './components/Appearance'

interface AccountState {
  token: string
  status: Exclude<AppearanceStatus, 'guest'>
  settings?: AppearanceSettings | null
  error?: string
}

interface AccountSession {
  token: string
  pending: AppearanceSettings | null
  saving: boolean
}

function savedSettings(response: AccountAppearanceResponse): AppearanceSettings | null {
  const { themeMode, accent, lightTheme, darkTheme } = response
  return themeMode && accent && lightTheme && darkTheme
    ? { theme: themeMode, accent, lightTheme, darkTheme }
    : null
}

export function useAccountAppearance(token: string | null) {
  const [guest, setGuest] = useGuestAppearance()
  const [account, setAccount] = useState<AccountState | null>(null)
  const activeSession = useRef<AccountSession | null>(null)
  const current = account?.token === token ? account : null
  const settings = current?.settings ?? guest
  const status: AppearanceStatus = token ? current?.status ?? 'loading' : 'guest'

  useApplyAppearance(settings)

  const load = useCallback(async (session: AccountSession) => {
    setAccount({ token: session.token, status: 'loading' })
    try {
      const response = await api.getAccountAppearance(session.token)
      if (activeSession.current === session) {
        const preferences = savedSettings(response)
        setAccount({ token: session.token, status: preferences ? 'ready' : 'account-default', settings: preferences })
      }
    } catch (cause) {
      if (activeSession.current === session) {
        setAccount({ token: session.token, status: 'load-error', error: errorMessage(cause) })
      }
    }
  }, [])

  useEffect(() => {
    if (!token) return
    const session: AccountSession = { token, pending: null, saving: false }
    activeSession.current = session
    void load(session)
    return () => {
      activeSession.current = null
    }
  }, [load, token])

  async function save(session: AccountSession) {
    if (session.saving) return
    session.saving = true
    try {
      while (session.pending && activeSession.current === session) {
        const requested = session.pending
        session.pending = null
        const { theme, ...preferences } = requested
        try {
          const saved = await api.updateAccountAppearance(session.token, { themeMode: theme, ...preferences })
          if (activeSession.current === session && !session.pending) {
            setAccount({ token: session.token, status: 'ready', settings: savedSettings(saved) })
          }
        } catch (cause) {
          if (activeSession.current !== session) return
          if (!session.pending) {
            session.pending = requested
            setAccount({ token: session.token, status: 'save-error', settings: requested, error: errorMessage(cause) })
            return
          }
        }
      }
    } finally {
      session.saving = false
    }
  }

  function onChange(next: AppearanceSettings) {
    if (!token) {
      setGuest(next)
      return
    }
    const session = activeSession.current
    if (!session || session.token !== token || status === 'loading' || status === 'load-error') return
    session.pending = next
    setAccount({ token, status: 'saving', settings: next })
    void save(session)
  }

  function onRetry() {
    const session = activeSession.current
    if (!session || session.token !== token) return
    if (status === 'load-error') {
      void load(session)
    } else if (status === 'save-error' && session.pending) {
      onChange(session.pending)
    }
  }

  return { settings, status, error: current?.error, onChange, onRetry }
}

function errorMessage(cause: unknown) {
  return cause instanceof Error ? cause.message : '暂时无法连接账户设置服务'
}
