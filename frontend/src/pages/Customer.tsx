import { useState, type FormEvent } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { api, json } from '../api'
import { useAuth } from '../auth'
import { Empty, Field, Loading, money, Notice, addMoney, multiplyMoney } from '../ui'
import type { Address, Cart, Fulfillment, Profile } from '../types'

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
export function CartPage() {
  const { t } = useTranslation()
  const client = useQueryClient()
  const { data, error, isPending } = useQuery({
    queryKey: ['cart'],
    queryFn: () => api<Cart>('/api/cart'),
  })
  const change = useMutation({
    mutationFn: ({ id, quantity }: { id: number; quantity: number }) =>
      api(`/api/cart/items/${id}`, quantity === 0 ? json('DELETE') : json('PUT', { quantity })),
    onSuccess: () => client.invalidateQueries({ queryKey: ['cart'] }),
  })
  return (
    <section className="section">
      <span className="eyebrow">YOUR EVERYDAY ESSENTIALS</span>
      <h1>{t('cartTitle')}</h1>
      <p className="muted">{t('cartNote')}</p>
      <Notice error={error || change.error} />
      {isPending ? (
        <Loading />
      ) : !data?.items.length ? (
        <Empty>
          <p>{t('empty')}</p>
          <Link className="button" to="/">
            {t('continue')}
          </Link>
        </Empty>
      ) : (
        <div className="checkout-grid">
          <div className="panel">
            {data.items.map((item) => (
              <div className="cart-row" key={item.variantId}>
                <div>
                  <Link to={`/products/${item.productId}`}>
                    <strong>{item.name}</strong>
                  </Link>
                  <small>{item.sku}</small>
                  <span>{money(item.price)}</span>
                  {(!item.active || item.availableStock < item.quantity) && (
                    <span className="danger">{t('soldOut')}</span>
                  )}
                </div>
                <div className="quantity">
                  <button
                    disabled={change.isPending}
                    onClick={() =>
                      change.mutate({ id: item.variantId, quantity: item.quantity - 1 })
                    }
                    aria-label="−"
                  >
                    −
                  </button>
                  <span>{item.quantity}</span>
                  <button
                    disabled={change.isPending || item.quantity >= item.availableStock}
                    onClick={() =>
                      change.mutate({ id: item.variantId, quantity: item.quantity + 1 })
                    }
                    aria-label="+"
                  >
                    +
                  </button>
                </div>
                <strong>{money(multiplyMoney(item.price, item.quantity))}</strong>
                <button
                  className="text-button"
                  disabled={change.isPending}
                  onClick={() => change.mutate({ id: item.variantId, quantity: 0 })}
                >
                  {t('remove')}
                </button>
              </div>
            ))}
          </div>
          <aside className="panel summary">
            <h2>{t('cart')}</h2>
            <div>
              <span>{t('subtotal')}</span>
              <strong>{money(data.totalAmount)}</strong>
            </div>
            <small>{t('cartNote')}</small>
            <Link className="button" to="/checkout">
              {t('checkout')} →
            </Link>
            <Link to="/">{t('continue')}</Link>
          </aside>
        </div>
      )}
    </section>
  )
}
function AddressForm({ onSuccess, initial }: { onSuccess: () => void; initial?: Address }) {
  const { t } = useTranslation()
  const mutation = useMutation({
    mutationFn: (form: FormData) =>
      api(
        `/api/me/addresses${initial ? `/${initial.id}` : ''}`,
        json(
          initial ? 'PUT' : 'POST',
          Object.fromEntries(
            [...form.entries()].map(([key, value]) => [
              key,
              key === 'defaultAddress' ? true : value,
            ]),
          ),
        ),
      ),
    onSuccess,
  })
  return (
    <form
      className="form-grid"
      onSubmit={(e) => {
        e.preventDefault()
        mutation.mutate(new FormData(e.currentTarget))
      }}
    >
      {(['recipient', 'phone', 'province', 'district', 'ward', 'line1'] as const).map((key) => (
        <Field key={key} label={t(key)}>
          <input
            name={key}
            defaultValue={initial?.[key]}
            required
            maxLength={key === 'phone' ? 20 : 200}
            type={key === 'phone' ? 'tel' : 'text'}
          />
        </Field>
      ))}
      <label className="check">
        <input type="checkbox" name="defaultAddress" defaultChecked={initial?.defaultAddress} />
        {t('defaultAddress')}
      </label>
      <Notice error={mutation.error} />
      <button className="button" disabled={mutation.isPending}>
        {t('save')}
      </button>
    </form>
  )
}
export function Account() {
  const { t } = useTranslation()
  const client = useQueryClient()
  const [edit, setEdit] = useState<Address | null | undefined>(undefined)
  const profile = useQuery({ queryKey: ['profile'], queryFn: () => api<Profile>('/api/me') })
  const addresses = useQuery({
    queryKey: ['addresses'],
    queryFn: () => api<Address[]>('/api/me/addresses'),
  })
  const save = useMutation({
    mutationFn: (form: FormData) => api('/api/me', json('PUT', Object.fromEntries(form))),
    onSuccess: () => client.invalidateQueries({ queryKey: ['profile'] }),
  })
  const remove = useMutation({
    mutationFn: (id: number) => api(`/api/me/addresses/${id}`, json('DELETE')),
    onSuccess: () => client.invalidateQueries({ queryKey: ['addresses'] }),
  })
  function saved() {
    setEdit(undefined)
    void client.invalidateQueries({ queryKey: ['addresses'] })
  }
  return (
    <section className="section narrow">
      <h1>{t('account')}</h1>
      <Notice error={profile.error || addresses.error || remove.error} />
      <div className="panel">
        <h2>{t('profile')}</h2>
        {profile.data && (
          <form
            className="form-grid"
            onSubmit={(e) => {
              e.preventDefault()
              save.mutate(new FormData(e.currentTarget))
            }}
          >
            <Field label={t('displayName')}>
              <input
                name="displayName"
                defaultValue={profile.data.displayName}
                required
                maxLength={120}
              />
            </Field>
            <Field label={t('phone')}>
              <input name="phone" defaultValue={profile.data.phone} maxLength={20} />
            </Field>
            <p>{profile.data.email}</p>
            <Notice error={save.error} />
            <button className="button" disabled={save.isPending}>
              {t('save')}
            </button>
            {save.isSuccess && <span role="status">{t('saved')}</span>}
          </form>
        )}
      </div>
      <div className="panel">
        <div className="section-title">
          <h2>{t('addresses')}</h2>
          <button className="button secondary" onClick={() => setEdit(null)}>
            {t('newAddress')}
          </button>
        </div>
        {addresses.data?.map((a) => (
          <div className="address-row" key={a.id}>
            <p>
              <strong>{a.recipient}</strong> · {a.phone}
              <br />
              {a.line1}, {a.ward}, {a.district}, {a.province}
              {a.defaultAddress && <small>{t('defaultAddress')}</small>}
            </p>
            <div>
              <button className="text-button" onClick={() => setEdit(a)}>
                {t('edit')}
              </button>
              <button
                className="text-button"
                disabled={remove.isPending}
                onClick={() => remove.mutate(a.id)}
              >
                {t('remove')}
              </button>
            </div>
          </div>
        ))}
        {edit !== undefined && (
          <AddressForm key={edit?.id ?? 'new'} initial={edit ?? undefined} onSuccess={saved} />
        )}
      </div>
    </section>
  )
}
export function Checkout() {
  const { t } = useTranslation()
  const client = useQueryClient()
  const navigate = useNavigate()
  const cart = useQuery({ queryKey: ['cart'], queryFn: () => api<Cart>('/api/cart') })
  const addresses = useQuery({
    queryKey: ['addresses'],
    queryFn: () => api<Address[]>('/api/me/addresses'),
  })
  const config = useQuery({
    queryKey: ['shop-config'],
    queryFn: () => api<{ shippingFee: number }>('/api/shop-config'),
  })
  const [key] = useState(() => crypto.randomUUID())
  const [attempt, setAttempt] = useState<unknown>(null)
  const order = useMutation({
    mutationFn: (body: unknown) => api<Fulfillment>('/api/checkout', json('POST', body, key)),
    onSuccess: (result) => {
      void client.invalidateQueries({ queryKey: ['cart'] })
      void client.invalidateQueries({ queryKey: ['orders'] })
      navigate(`/orders/${result.order.id}?placed=true`)
    },
  })
  function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    if (!cart.data) return
    const form = new FormData(e.currentTarget)
    const body = attempt ?? {
      cartRevision: cart.data.revision,
      addressId: Number(form.get('addressId')),
      note: String(form.get('note')),
      paymentMethod: 'COD',
    }
    setAttempt(body)
    order.mutate(body)
  }
  if (cart.isPending || addresses.isPending || config.isPending) return <Loading />
  return (
    <section className="section">
      <h1>{t('checkoutTitle')}</h1>
      <Notice error={cart.error || addresses.error || config.error} />
      {!cart.data?.items.length ? (
        <Empty>
          <Link to="/">{t('continue')}</Link>
        </Empty>
      ) : (
        <form className="checkout-grid" onSubmit={submit}>
          <div className="panel">
            <h2>{t('address')}</h2>
            {addresses.data?.length ? (
              <div className="address-list">
                {addresses.data.map((a, i) => (
                  <label className="address-choice" key={a.id}>
                    <input
                      type="radio"
                      name="addressId"
                      value={a.id}
                      defaultChecked={
                        a.defaultAddress ||
                        (i === 0 && !addresses.data.some((x) => x.defaultAddress))
                      }
                      required
                      disabled={!!attempt}
                    />
                    <span>
                      <strong>{a.recipient}</strong> · {a.phone}
                      <br />
                      {a.line1}, {a.ward}, {a.district}, {a.province}
                    </span>
                  </label>
                ))}
              </div>
            ) : (
              <p>
                <Link to="/account">{t('newAddress')} →</Link>
              </p>
            )}
            <Field label={t('note')}>
              <textarea name="note" maxLength={500} disabled={!!attempt} />
            </Field>
            <div className="delivery-note">
              <strong>{t('cod')}</strong>
              <p>{t('codNote')}</p>
            </div>
          </div>
          <aside className="panel summary">
            <h2>{t('order')}</h2>
            {cart.data.items.map((item) => (
              <div key={item.variantId}>
                <span>
                  {item.name} × {item.quantity}
                </span>
                <strong>{money(multiplyMoney(item.price, item.quantity))}</strong>
              </div>
            ))}
            <div className="divider" />
            <div>
              <span>{t('subtotal')}</span>
              <strong>{money(cart.data.totalAmount)}</strong>
            </div>
            <div>
              <span>{t('shipping')}</span>
              <strong>{money(config.data?.shippingFee)}</strong>
            </div>
            <div className="summary-total">
              <span>{t('total')}</span>
              <strong>
                {money(addMoney(cart.data.totalAmount, config.data?.shippingFee ?? 0))}
              </strong>
            </div>
            <Notice error={order.error} />
            <button
              className="button"
              disabled={order.isPending || !addresses.data?.length || !config.data}
            >
              {t(attempt && order.isError ? 'retry' : 'placeOrder')} →
            </button>
            {order.isError && (
              <button
                type="button"
                className="text-button"
                onClick={() => window.location.reload()}
              >
                {t('back')}
              </button>
            )}
          </aside>
        </form>
      )}
    </section>
  )
}
