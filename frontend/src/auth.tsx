import { createContext, useContext, useEffect, useState, useRef, type ReactNode } from 'react'
import { Navigate, useLocation } from 'react-router-dom'
import { useQueryClient } from '@tanstack/react-query'
import { api, csrfToken, json, refresh, setToken } from './api'
import type { Token, User } from './types'

interface Auth {
  user: User | null
  ready: boolean
  login: (email: string, password: string) => Promise<void>
  logout: () => Promise<void>
}
const Context = createContext<Auth | null>(null)
export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<User | null>(null)
  const [ready, setReady] = useState(false)
  const userRef = useRef<User | null>(null)
  const queries = useQueryClient()
  useEffect(() => {
    let live = true
    void refresh().then((token) => {
      if (live) {
        userRef.current = token?.user ?? null
        setUser(token?.user ?? null)
        setReady(true)
      }
    })
    const expired = () => {
      userRef.current = null
      setUser(null)
      queries.clear()
    }
    window.addEventListener('auth-expired', expired)
    const refreshed = (event: Event) => {
      const next = (event as CustomEvent<User>).detail
      const old = userRef.current
      if (old && (old.id !== next.id || old.role !== next.role)) queries.clear()
      userRef.current = next
      setUser(next)
    }
    window.addEventListener('auth-refreshed', refreshed)
    return () => {
      live = false
      window.removeEventListener('auth-expired', expired)
      window.removeEventListener('auth-refreshed', refreshed)
    }
  }, [queries])
  async function login(email: string, password: string) {
    await csrfToken()
    const token = await api<Token>('/api/auth/web/login', json('POST', { email, password }))
    queries.clear()
    setToken(token.accessToken)
    userRef.current = token.user
    setUser(token.user)
  }
  async function logout() {
    await csrfToken()
    await api('/api/auth/logout', json('POST'))
    setToken(null)
    userRef.current = null
    setUser(null)
    queries.clear()
  }
  return <Context.Provider value={{ user, ready, login, logout }}>{children}</Context.Provider>
}
export function useAuth() {
  const value = useContext(Context)
  if (!value) throw new Error('Missing AuthProvider')
  return value
}
export function Protected({ children, admin = false }: { children: ReactNode; admin?: boolean }) {
  const { user, ready } = useAuth()
  const location = useLocation()
  if (!ready)
    return (
      <div className="loading" aria-busy="true">
        …
      </div>
    )
  if (!user)
    return (
      <Navigate
        to={`/login?next=${encodeURIComponent(location.pathname + location.search)}`}
        replace
      />
    )
  if (admin && user.role !== 'ADMIN') return <Navigate to="/" replace />
  return children
}
