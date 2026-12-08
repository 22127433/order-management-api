import { useMutation } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { api, json } from '../api'
import { useAuth } from '../auth'
import { Field, Notice } from '../ui'

export function AuthPage({ register = false }: { register?: boolean }) {
  const { t } = useTranslation()
  const { login } = useAuth()
  const [params] = useSearchParams()
  const navigate = useNavigate()
  const mutation = useMutation({
    mutationFn: async (form: FormData) => {
      const email = String(form.get('email'))
      const password = String(form.get('password'))
      if (register) await api('/api/auth/register', json('POST', { email, password }))
      await login(email, password)
    },
    onSuccess: () => {
      const next = params.get('next')
      navigate(next?.startsWith('/') && !next.startsWith('//') ? next : '/')
    },
  })
  return (
    <section className="auth-page">
      <div className="auth-aside">
        <span className="eyebrow">WELCOME TO TECHNEST</span>
        <h1>{t('heroTitle')}</h1>
        <p>{t('heroText')}</p>
        <div className="auth-decoration">
          tn<span>↗</span>
        </div>
      </div>
      <form
        className="panel auth-form"
        onSubmit={(e) => {
          e.preventDefault()
          mutation.mutate(new FormData(e.currentTarget))
        }}
      >
        <h2>{t(register ? 'register' : 'login')}</h2>
        <Field label={t('email')}>
          <input name="email" type="email" autoComplete="email" maxLength={254} required />
        </Field>
        <Field label={t('password')}>
          <input
            name="password"
            type="password"
            autoComplete={register ? 'new-password' : 'current-password'}
            minLength={12}
            maxLength={72}
            required
          />
        </Field>
        <small>{t('passwordHint')}</small>
        <Notice error={mutation.error} />
        <button className="button" disabled={mutation.isPending}>
          {t(register ? 'register' : 'login')} →
        </button>
        <p>
          {t(register ? 'haveAccount' : 'noAccount')}{' '}
          <Link to={`${register ? '/login' : '/register'}?${params}`}>
            {t(register ? 'login' : 'register')}
          </Link>
        </p>
      </form>
    </section>
  )
}
