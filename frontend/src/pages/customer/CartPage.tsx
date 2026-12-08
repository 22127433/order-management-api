import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Link } from 'react-router-dom'
import { api, json } from '../../api'
import type { Cart } from '../../types'
import { Empty, Loading, money, multiplyMoney, Notice } from '../../ui'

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
