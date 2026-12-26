import { useCallback, useEffect, useState } from 'react'
import type { AnchorHTMLAttributes } from 'react'

export type Navigate = (href: string, replace?: boolean) => void

function readLocation() {
  const { pathname, search, hash } = window.location
  return { pathname: pathname.replace(/\/+$/, '') || '/', search, hash }
}

export function useLocation() {
  const [location, setLocation] = useState(readLocation)

  useEffect(() => {
    const update = () => setLocation(readLocation())
    window.addEventListener('popstate', update)
    window.addEventListener('hashchange', update)
    return () => {
      window.removeEventListener('popstate', update)
      window.removeEventListener('hashchange', update)
    }
  }, [])

  const navigate = useCallback<Navigate>((href, replace = false) => {
    const { pathname, search, hash } = window.location
    if (href === pathname + search + hash) return
    if (replace) window.history.replaceState(null, '', href)
    else window.history.pushState(null, '', href)
    setLocation(readLocation())
  }, [])

  useEffect(() => {
    if (!location.hash) {
      window.scrollTo(0, 0)
      return
    }
    const frame = window.requestAnimationFrame(() => {
      document.getElementById(location.hash.slice(1))?.scrollIntoView()
    })
    return () => window.cancelAnimationFrame(frame)
  }, [location.pathname, location.hash])

  return { ...location, navigate }
}

export function RouteLink({ href, navigate, onClick, ...attributes }: Omit<AnchorHTMLAttributes<HTMLAnchorElement>, 'href'> & {
  href: string
  navigate: Navigate
}) {
  return <a {...attributes} href={href} onClick={event => {
    onClick?.(event)
    if (event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return
    event.preventDefault()
    navigate(href)
  }} />
}
