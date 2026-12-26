import { Check, CircleAlert, LoaderCircle, Monitor, Moon, Palette, RotateCw, Sun, X } from 'lucide-react'
import { useEffect, useId, useLayoutEffect, useRef, useState } from 'react'
import type { CSSProperties, KeyboardEvent } from 'react'
import { createPortal } from 'react-dom'
import './Appearance.css'

const THEME_OPTIONS = [
  { value: 'system', label: '跟随系统', Icon: Monitor },
  { value: 'light', label: '浅色', Icon: Sun },
  { value: 'dark', label: '深色', Icon: Moon },
] as const

const LIGHT_THEMES = [
  { value: 'default', label: '标准浅色' },
  { value: 'high-contrast', label: '高对比浅色' },
] as const

const DARK_THEMES = [
  { value: 'default', label: '标准深色' },
  { value: 'dimmed', label: '柔和深色' },
  { value: 'high-contrast', label: '高对比深色' },
] as const

const ACCENT_OPTIONS = [
  { value: 'blue', label: '蓝色' },
  { value: 'violet', label: '紫色' },
  { value: 'teal', label: '青色' },
  { value: 'rose', label: '玫瑰色' },
  { value: 'amber', label: '琥珀色' },
  { value: 'indigo', label: '靛蓝色' },
] as const

export type ThemePreference = (typeof THEME_OPTIONS)[number]['value']
export type AccentColor = (typeof ACCENT_OPTIONS)[number]['value']
export type LightTheme = (typeof LIGHT_THEMES)[number]['value']
export type DarkTheme = (typeof DARK_THEMES)[number]['value']
export type AppearanceStatus = 'guest' | 'loading' | 'account-default' | 'ready' | 'saving' | 'load-error' | 'save-error'

export interface AppearanceSettings {
  theme: ThemePreference
  accent: AccentColor
  lightTheme: LightTheme
  darkTheme: DarkTheme
}

interface AppearanceProps {
  settings: AppearanceSettings
  onChange: (settings: AppearanceSettings) => void
  status: AppearanceStatus
  error?: string | null
  onRetry?: () => void
}

const STORAGE_KEY = 'jarvis:appearance'
export const DEFAULT_APPEARANCE: AppearanceSettings = { theme: 'system', accent: 'blue', lightTheme: 'default', darkTheme: 'default' }

function readSettings(): AppearanceSettings {
  try {
    const stored = localStorage.getItem(STORAGE_KEY)
    const settings = stored ? (JSON.parse(stored) as Partial<AppearanceSettings> | null) : null
    return {
      theme: THEME_OPTIONS.find(({ value }) => value === settings?.theme)?.value ?? DEFAULT_APPEARANCE.theme,
      accent: ACCENT_OPTIONS.find(({ value }) => value === settings?.accent)?.value ?? DEFAULT_APPEARANCE.accent,
      lightTheme: LIGHT_THEMES.find(({ value }) => value === settings?.lightTheme)?.value ?? DEFAULT_APPEARANCE.lightTheme,
      darkTheme: DARK_THEMES.find(({ value }) => value === settings?.darkTheme)?.value ?? DEFAULT_APPEARANCE.darkTheme,
    }
  } catch {
    return DEFAULT_APPEARANCE
  }
}

/**
 * 读取并保存访客的设备外观，兼容只保存显示模式与强调色的旧设置。
 */
export function useGuestAppearance(): [AppearanceSettings, (settings: AppearanceSettings) => void] {
  const [settings, setSettings] = useState(readSettings)

  useEffect(() => {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(settings))
    } catch {
      // 存储受限时仍可在当前页面更改外观。
    }
  }, [settings])

  return [settings, setSettings]
}

/**
 * 将生效的外观设置应用到页面，并在跟随系统时响应设备主题变化。
 */
export function useApplyAppearance({ theme, accent, lightTheme, darkTheme }: AppearanceSettings): void {
  useLayoutEffect(() => {
    const root = document.documentElement
    root.dataset.accent = accent
    const applyTheme = (resolved: Exclude<ThemePreference, 'system'>) => {
      root.dataset.theme = resolved
      root.dataset.themeVariant = resolved === 'dark' ? darkTheme : lightTheme
      const canvas = getComputedStyle(root).getPropertyValue('--canvas').trim()
      if (canvas) document.querySelector('meta[name="theme-color"]')?.setAttribute('content', canvas)
    }
    if (theme !== 'system') {
      applyTheme(theme)
      return
    }

    const media = window.matchMedia('(prefers-color-scheme: dark)')
    const apply = () => {
      applyTheme(media.matches ? 'dark' : 'light')
    }
    apply()
    media.addEventListener('change', apply)
    return () => media.removeEventListener('change', apply)
  }, [theme, accent, lightTheme, darkTheme])
}

const statusText: Record<AppearanceStatus, string> = {
  guest: '外观偏好保存在此浏览器',
  loading: '正在读取账号外观',
  'account-default': '账号尚未设置，当前使用浏览器外观。',
  ready: '外观偏好已同步到账号',
  saving: '正在保存到账号',
  'load-error': '无法读取账号外观',
  'save-error': '无法保存账号外观',
}

function ThemePreview({ tone, variant }: { tone: 'light' | 'dark'; variant: LightTheme | DarkTheme }) {
  return <span className="appearance__preview" data-tone={tone} data-variant={variant} aria-hidden="true">
    <span className="appearance__preview-bar"><i /><i /><i /></span>
    <span className="appearance__preview-sidebar"><i /><i /><i /></span>
    <span className="appearance__preview-main"><i /><i /><i /></span>
  </span>
}

/**
 * 提供显示模式、日夜主题预览及强调色选择，并显示外观偏好的同步状态。
 */
export function Appearance({ settings, onChange, status, error, onRetry }: AppearanceProps) {
  const { theme, accent, lightTheme, darkTheme } = settings
  const disabled = status === 'loading' || status === 'load-error'
  const failed = status === 'load-error' || status === 'save-error'
  const [open, setOpen] = useState(false)
  const panelId = useId()
  const titleId = useId()
  const panel = useRef<HTMLDivElement>(null)
  const trigger = useRef<HTMLButtonElement>(null)
  const closeButton = useRef<HTMLButtonElement>(null)

  useLayoutEffect(() => {
    if (!open) return
    const dialog = panel.current
    const button = trigger.current
    if (!dialog || !button) return

    const alignPanel = () => {
      const bounds = button.getBoundingClientRect()
      const margin = 12
      const width = document.documentElement.clientWidth
      const height = window.innerHeight
      const top = Math.min(bounds.bottom + 10, Math.max(margin, height - 130))
      dialog.style.left = `${Math.max(margin, Math.min(bounds.right - dialog.offsetWidth, width - dialog.offsetWidth - margin))}px`
      dialog.style.top = `${top}px`
      dialog.style.maxHeight = `${Math.max(0, height - top - margin)}px`
    }
    alignPanel()
    const focusTarget = dialog.querySelector<HTMLInputElement>('input:checked:not(:disabled)') ?? closeButton.current
    focusTarget?.focus({ preventScroll: true })

    const dismissOutside = (event: Event) => {
      if (event.target instanceof Node && !dialog.contains(event.target) && !button.contains(event.target)) {
        setOpen(false)
      }
    }
    window.addEventListener('resize', alignPanel)
    window.addEventListener('scroll', alignPanel)
    document.addEventListener('pointerdown', dismissOutside)
    document.addEventListener('focusin', dismissOutside)
    return () => {
      window.removeEventListener('resize', alignPanel)
      window.removeEventListener('scroll', alignPanel)
      document.removeEventListener('pointerdown', dismissOutside)
      document.removeEventListener('focusin', dismissOutside)
    }
  }, [open])

  function dismiss() {
    setOpen(false)
    trigger.current?.focus()
  }

  function handleEscape(event: KeyboardEvent<HTMLElement>) {
    if (!open || event.key !== 'Escape') return
    event.preventDefault()
    event.stopPropagation()
    dismiss()
  }

  return <div className="appearance">
      <button
        ref={trigger}
        type="button"
        className="appearance__trigger"
        aria-label="外观设置"
        title="外观设置"
        aria-expanded={open}
        aria-haspopup="dialog"
        aria-controls={open ? panelId : undefined}
        onClick={() => setOpen((previous) => !previous)}
        onKeyDown={handleEscape}
      >
        <Palette size={18} aria-hidden="true" />
      </button>

      {open && createPortal(<div ref={panel} className="appearance__panel" id={panelId} role="dialog" aria-labelledby={titleId}
        onKeyDown={handleEscape}>
        <header className="appearance__header">
          <h2 id={titleId}>外观设置</h2>
          <button ref={closeButton} className="appearance__close" type="button" aria-label="关闭外观设置" onClick={dismiss}>
            <X size={17} aria-hidden="true" />
          </button>
        </header>

        <fieldset className="appearance__group" disabled={disabled}>
          <legend>主题模式</legend>
          <div className="appearance__modes">
            {THEME_OPTIONS.map(({ value, label, Icon }) => (
              <label className="appearance__option" key={value}>
                <input
                  type="radio"
                  name={`${panelId}-theme`}
                  value={value}
                  checked={theme === value}
                  onChange={() => onChange({ ...settings, theme: value })}
                />
                <span className="appearance__mode">
                  <Icon size={17} aria-hidden="true" />
                  {label}
                </span>
              </label>
            ))}
          </div>
        </fieldset>

        <fieldset className="appearance__group" disabled={disabled}>
          <legend>日夜主题</legend>
          <div className="appearance__variants">
            <label className="appearance__variant">
              <ThemePreview tone="light" variant={lightTheme} />
              <span><Sun size={15} aria-hidden="true" />白天主题</span>
              <select value={lightTheme} onChange={event => onChange({ ...settings, lightTheme: event.target.value as LightTheme })}>
                {LIGHT_THEMES.map(({ value, label }) => <option key={value} value={value}>{label}</option>)}
              </select>
            </label>
            <label className="appearance__variant">
              <ThemePreview tone="dark" variant={darkTheme} />
              <span><Moon size={15} aria-hidden="true" />夜间主题</span>
              <select value={darkTheme} onChange={event => onChange({ ...settings, darkTheme: event.target.value as DarkTheme })}>
                {DARK_THEMES.map(({ value, label }) => <option key={value} value={value}>{label}</option>)}
              </select>
            </label>
          </div>
        </fieldset>

        <fieldset className="appearance__group" disabled={disabled}>
          <legend>强调色</legend>
          <div className="appearance__colors">
            {ACCENT_OPTIONS.map(({ value, label }) => (
              <label className="appearance__option" key={value}>
                <input
                  type="radio"
                  name={`${panelId}-accent`}
                  value={value}
                  checked={accent === value}
                  onChange={() => onChange({ ...settings, accent: value })}
                />
                <span
                  className="appearance__color"
                  style={{ '--appearance-swatch': 'var(--palette-' + value + ')' } as CSSProperties}
                >
                  <span className="appearance__swatch" aria-hidden="true"><Check size={15} strokeWidth={2.8} /></span>
                  <span>{label}</span>
                </span>
              </label>
            ))}
          </div>
        </fieldset>

        <footer className={'appearance__status' + (failed ? ' appearance__status--error' : '')}>
          <p role={failed ? 'alert' : 'status'}>
            {failed ? <CircleAlert size={15} aria-hidden="true" />
              : (status === 'loading' || status === 'saving') && <LoaderCircle className="appearance__spinner" size={15} aria-hidden="true" />}
            {failed && error ? error : statusText[status]}
          </p>
          {failed && onRetry && <button type="button" onClick={() => {
            closeButton.current?.focus({ preventScroll: true })
            onRetry()
          }}><RotateCw size={14} aria-hidden="true" />重试</button>}
        </footer>
      </div>, document.body)}
  </div>
}
