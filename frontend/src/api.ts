import type { Token } from './types'
import { withSessionLock } from './sessionLock'

let accessToken: string | null = null
let refreshPromise: Promise<Token | null> | null = null
export class ApiFailure extends Error {
  constructor(
    public status: number,
    public payload: { message?: string; fieldErrors?: { field: string; message: string }[] },
  ) {
    super(payload.message ?? `HTTP ${status}`)
  }
}
function csrf() {
  return document.cookie
    .split('; ')
    .find((c) => c.startsWith('XSRF-TOKEN='))
    ?.slice('XSRF-TOKEN='.length)
}
export function setToken(value: string | null) {
  accessToken = value
}
export async function csrfToken() {
  const response = await fetch('/api/auth/csrf', {
    credentials: 'same-origin',
    signal: AbortSignal.timeout(15_000),
  })
  if (!response.ok)
    throw new ApiFailure(response.status, { message: 'Cannot initialize browser session' })
}
export async function refresh(): Promise<Token | null> {
  if (!refreshPromise)
    refreshPromise = withSessionLock(async () => {
      // Acquire before CSRF/fetch: the cookie is read by the browser only after the previous rotation ends.
      await csrfToken()
      const response = await fetch('/api/auth/refresh', {
        method: 'POST',
        credentials: 'same-origin',
        headers: { 'X-XSRF-TOKEN': decodeURIComponent(csrf() ?? '') },
        signal: AbortSignal.timeout(15_000),
      })
      if (!response.ok) {
        accessToken = null
        return null
      }
      const token: Token = await response.json()
      accessToken = token.accessToken
      window.dispatchEvent(new CustomEvent('auth-refreshed', { detail: token.user }))
      return token
    })
      .catch(() => {
        accessToken = null
        return null
      })
      .finally(() => {
        refreshPromise = null
      })
  return refreshPromise
}
export function browserLogin(email: string, password: string): Promise<Token> {
  return withSessionLock(async () => {
    await csrfToken()
    const token = await api<Token>('/api/auth/web/login', {
      ...json('POST', { email, password }),
      signal: AbortSignal.timeout(15_000),
    })
    setToken(token.accessToken)
    return token
  })
}
export function browserLogout(): Promise<void> {
  return withSessionLock(async () => {
    await csrfToken()
    await api('/api/auth/logout', { ...json('POST'), signal: AbortSignal.timeout(15_000) })
    setToken(null)
  })
}
export async function api<T>(
  path: string,
  options: RequestInit = {},
  retried = false,
  responseType: 'json' | 'blob' = 'json',
): Promise<T> {
  if (!path.startsWith('/api/')) throw new Error('Expected a same-origin API path')
  const headers = new Headers(options.headers)
  if (accessToken && !path.startsWith('/api/auth/'))
    headers.set('Authorization', `Bearer ${accessToken}`)
  if (options.body && !(options.body instanceof FormData))
    headers.set('Content-Type', 'application/json')
  if (csrf()) headers.set('X-XSRF-TOKEN', decodeURIComponent(csrf()!))
  let response: Response
  try {
    response = await fetch(path, { ...options, headers, credentials: 'same-origin' })
  } catch {
    throw new ApiFailure(0, { message: 'Network connection failed' })
  }
  if (response.status === 401 && !retried && !path.startsWith('/api/auth/')) {
    if (await refresh()) return api<T>(path, options, true, responseType)
    window.dispatchEvent(new Event('auth-expired'))
  }
  if (!response.ok) {
    const error = await response.json().catch(() => ({ message: `HTTP ${response.status}` }))
    throw new ApiFailure(response.status, error)
  }
  if (response.status === 204 || response.headers.get('content-length') === '0')
    return undefined as T
  if (responseType === 'blob') return (await response.blob()) as T
  const text = await response.text()
  return text ? (JSON.parse(text) as T) : (undefined as T)
}
export function json(method: string, body?: unknown, key?: string): RequestInit {
  return {
    method,
    headers: key ? { 'Idempotency-Key': key } : undefined,
    body: body === undefined ? undefined : JSON.stringify(body),
  }
}
