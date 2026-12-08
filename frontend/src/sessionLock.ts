// All cookie-changing browser auth operations use one same-origin, cross-tab lock.
export function withSessionLock<T>(operation: () => Promise<T>): Promise<T> {
  if (!navigator.locks) {
    return Promise.reject(
      new Error(
        'Browser sign-in requires Web Locks. Use a supported browser with HTTPS or localhost.',
      ),
    )
  }
  // Never bypass a busy lock: that could replay a rotated HttpOnly refresh cookie.
  return navigator.locks.request(
    'technest-browser-session',
    { signal: AbortSignal.timeout(30_000) },
    operation,
  )
}
