import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState, type FormEvent } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useNavigate } from 'react-router-dom'
import { api, json } from '../../api'
import type { Address, Cart, Fulfillment } from '../../types'
import { addMoney, Empty, Field, Loading, money, multiplyMoney, Notice } from '../../ui'

export function CheckoutPage() {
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
