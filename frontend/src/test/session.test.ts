import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

function deferred<T>() {
  let resolve!: (value: T) => void
  const promise = new Promise<T>((done) => {
    resolve = done
  })
  return { promise, resolve }
}
const token = {
  accessToken: 'test-access',
  user: { id: 1, email: 'test@example.test', role: 'CUSTOMER' },
}
function response(body: unknown = token, status = 200) {
  return new Response(status === 204 ? null : JSON.stringify(body), { status })
}

beforeEach(() => {
  vi.resetModules()
  let queue: Promise<unknown> = Promise.resolve()
  const request = vi.fn((_name: string, options: LockOptions, task: () => Promise<unknown>) => {
    const result = queue.then(() => {
      options.signal?.throwIfAborted()
      return task()
    })
    queue = result.catch(() => undefined)
    return result
  })
  vi.stubGlobal('navigator', { locks: { request } })
  document.cookie = 'XSRF-TOKEN=test-csrf; path=/'
})
afterEach(() => {
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
})

describe('browser session coordination', () => {
  it('coalesces concurrent refresh calls within one tab', async () => {
    const gate = deferred<Response>()
    const fetcher = vi.fn(async (path: string) =>
      path.endsWith('/csrf') ? response(null, 204) : gate.promise,
    )
    vi.stubGlobal('fetch', fetcher)
    const api = await import('../api')
    const first = api.refresh()
    const second = api.refresh()
    await vi.waitFor(() => expect(fetcher).toHaveBeenCalledTimes(2))
    gate.resolve(response())
    expect(await first).toEqual(token)
    expect(await second).toEqual(token)
    expect(fetcher.mock.calls.filter(([path]) => path.endsWith('/refresh'))).toHaveLength(1)
  })

  it('serializes independent tab modules and reads the latest cookie after the lock', async () => {
    const gate = deferred<void>()
    let cookieGeneration = 0
    const generations: number[] = []
    const fetcher = vi.fn(async (path: string) => {
      if (path.endsWith('/csrf')) return response(null, 204)
      generations.push(cookieGeneration)
      if (generations.length === 1) await gate.promise
      cookieGeneration++
      return response()
    })
    vi.stubGlobal('fetch', fetcher)
    const firstTab = await import('../api')
    vi.resetModules()
    const secondTab = await import('../api')
    const first = firstTab.refresh()
    await vi.waitFor(() => expect(generations).toEqual([0]))
    const second = secondTab.refresh()
    await vi.waitFor(() => expect(navigator.locks.request).toHaveBeenCalledTimes(2))
    expect(fetcher).toHaveBeenCalledTimes(2) // Waiting tab has not even initialized CSRF.
    gate.resolve()
    expect(await first).toEqual(token)
    expect(await second).toEqual(token)
    expect(generations).toEqual([0, 1])
    expect(vi.mocked(navigator.locks.request).mock.calls.map(([name]) => name)).toEqual([
      'technest-browser-session',
      'technest-browser-session',
    ])
  })

  it('releases a failed operation and clears single-tab state for a later retry', async () => {
    let attempts = 0
    vi.stubGlobal(
      'fetch',
      vi.fn(async (path: string) => {
        if (path.endsWith('/csrf')) return response(null, 204)
        if (++attempts === 1) throw new TypeError('Network failure')
        return response()
      }),
    )
    const api = await import('../api')
    expect(await api.refresh()).toBeNull()
    expect(await api.refresh()).toEqual(token)
    expect(attempts).toBe(2)
  })

  it('retries a protected API with the new in-memory access token', async () => {
    let attempts = 0
    const authorization: (string | null)[] = []
    vi.stubGlobal(
      'fetch',
      vi.fn(async (path: string, options: RequestInit) => {
        if (path.endsWith('/csrf')) return response(null, 204)
        if (path.endsWith('/refresh')) return response()
        authorization.push(new Headers(options.headers).get('Authorization'))
        return ++attempts === 1 ? response({ message: 'Expired' }, 401) : response({ id: 1 })
      }),
    )
    const api = await import('../api')
    api.setToken('expired-test-access')
    expect(await api.api('/api/me')).toEqual({ id: 1 })
    expect(authorization).toEqual(['Bearer expired-test-access', 'Bearer test-access'])
  })

  it('stops after a rejected refresh, clears access and emits expiration once', async () => {
    const expired = vi.fn()
    window.addEventListener('auth-expired', expired)
    try {
      const fetcher = vi.fn(async (path: string) =>
        path.endsWith('/csrf') ? response(null, 204) : response({ message: 'Unauthorized' }, 401),
      )
      vi.stubGlobal('fetch', fetcher)
      const api = await import('../api')
      api.setToken('expired-test-access')
      await expect(api.api('/api/me')).rejects.toMatchObject({ status: 401 })
      expect(expired).toHaveBeenCalledTimes(1)
      expect(fetcher).toHaveBeenCalledTimes(3)
      await api.api('/api/me', {}, true).catch(() => undefined)
      expect(
        new Headers((fetcher.mock.calls.at(-1) as unknown as [string, RequestInit])[1].headers).has(
          'Authorization',
        ),
      ).toBe(false)
    } finally {
      window.removeEventListener('auth-expired', expired)
    }
  })

  it('does not send cookie auth without Web Locks support', async () => {
    vi.stubGlobal('navigator', {})
    const fetcher = vi.fn()
    vi.stubGlobal('fetch', fetcher)
    const api = await import('../api')
    expect(await api.refresh()).toBeNull()
    await expect(api.browserLogin('test@example.test', 'test-only-password')).rejects.toThrow(
      'Web Locks',
    )
    expect(fetcher).not.toHaveBeenCalled()
  })

  it('does not bypass a timed-out lock and permits the next acquisition', async () => {
    vi.mocked(navigator.locks.request).mockRejectedValueOnce(
      new DOMException('Timed out', 'TimeoutError'),
    )
    const fetcher = vi.fn(async (path: string) =>
      path.endsWith('/csrf') ? response(null, 204) : response(),
    )
    vi.stubGlobal('fetch', fetcher)
    const api = await import('../api')
    expect(await api.refresh()).toBeNull()
    expect(fetcher).not.toHaveBeenCalled()
    expect(await api.refresh()).toEqual(token)
  })

  it('serializes login and logout with refresh using the same session lock', async () => {
    const paths: string[] = []
    vi.stubGlobal(
      'fetch',
      vi.fn(async (path: string) => {
        paths.push(path)
        return path.endsWith('/csrf') || path.endsWith('/logout') ? response(null, 204) : response()
      }),
    )
    const api = await import('../api')
    const results = await Promise.all([
      api.refresh(),
      api.browserLogin('test@example.test', 'test-only-password'),
      api.browserLogout(),
    ])
    expect(results).toEqual([token, token, undefined])
    expect(paths).toEqual([
      '/api/auth/csrf',
      '/api/auth/refresh',
      '/api/auth/csrf',
      '/api/auth/web/login',
      '/api/auth/csrf',
      '/api/auth/logout',
    ])
    expect(navigator.locks.request).toHaveBeenCalledTimes(3)
  })

  it('rejects CSRF initialization errors without rotating the cookie', async () => {
    const fetcher = vi.fn(async () => response(null, 503))
    vi.stubGlobal('fetch', fetcher)
    const api = await import('../api')
    expect(await api.refresh()).toBeNull()
    expect(fetcher).toHaveBeenCalledTimes(1)
    expect(fetcher.mock.calls[0]).toEqual([
      '/api/auth/csrf',
      expect.objectContaining({ signal: expect.any(AbortSignal) }),
    ])
  })
})
