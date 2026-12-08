import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { api, json } from '../api'
import { useAuth } from '../auth'
import type { Detail } from '../types'
import { Loading, money, Notice, ProductArt } from '../ui'

export function ProductDetailPage() {
  const { id } = useParams()
  const { t, i18n } = useTranslation()
  const { user } = useAuth()
  const navigate = useNavigate()
  const client = useQueryClient()
  const [choices, setChoices] = useState<Record<number, number>>({})
  const [quantity, setQuantity] = useState(1)
  const [image, setImage] = useState(0)
  const { data, error, isPending } = useQuery({
    queryKey: ['product', id, i18n.language],
    queryFn: () => api<Detail>(`/api/catalog/products/${id}?lang=${i18n.language}`),
  })
  const selected = data?.variants.find(
    (v) =>
      data.options.length === 0 ||
      (data.options.every((o) => choices[o.id]) &&
        v.valueIds.length === data.options.length &&
        Object.values(choices).every((value) => v.valueIds.includes(value))),
  )
  const add = useMutation({
    mutationFn: () => api('/api/cart/items', json('POST', { variantId: selected!.id, quantity })),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['cart'] })
    },
  })
  if (isPending) return <Loading />
  if (!data) return <Notice error={error} />
  return (
    <section className="section">
      <Link className="back-link" to="/">
        ← {t('continue')}
      </Link>
      <div className="detail-grid">
        <div>
          <div className="detail-photo">
            {data.images.length ? (
              <img src={data.images[image]?.url ?? data.images[0].url} alt={data.product.name} />
            ) : (
              <ProductArt />
            )}
          </div>
          <div className="thumbnails">
            {data.images.map((item, i) => (
              <button
                key={item.id}
                className={image === i ? 'selected' : ''}
                onClick={() => setImage(i)}
                aria-label={`${t('image')} ${i + 1}`}
              >
                <img src={item.url} alt="" />
              </button>
            ))}
          </div>
        </div>
        <div className="detail-copy">
          <span className="eyebrow">TECHNEST / THE EVERYDAY COLLECTION</span>
          <h1>{data.product.name}</h1>
          <p className="detail-price">{money(selected?.price ?? data.product.minPrice)}</p>
          <p className="description">{data.product.description}</p>
          <div className="divider" />
          {data.options.map((option) => (
            <fieldset className="options" key={option.id}>
              <legend>{option.name}</legend>
              {option.values.map((value) => (
                <button
                  key={value.id}
                  className={choices[option.id] === value.id ? 'option selected' : 'option'}
                  onClick={() => {
                    setChoices((c) => ({ ...c, [option.id]: value.id }))
                    add.reset()
                  }}
                >
                  {value.label}
                </button>
              ))}
            </fieldset>
          ))}
          <p className="muted">
            {selected
              ? `${selected.sku} · ${selected.stockQuantity ? t('stock', { count: selected.stockQuantity }) : t('soldOut')}`
              : t('chooseVariant')}
          </p>
          <div className="buy-row">
            <input
              type="number"
              aria-label={t('quantity')}
              min="1"
              max={selected?.stockQuantity || 1}
              value={quantity}
              onChange={(e) => setQuantity(Number(e.target.value))}
            />
            <button
              className="button"
              disabled={
                !selected || selected.stockQuantity < quantity || quantity < 1 || add.isPending
              }
              onClick={() => (user ? add.mutate() : navigate(`/login?next=/products/${id}`))}
            >
              {t('add')} →
            </button>
          </div>
          <Notice error={add.error} />
          {add.isSuccess && (
            <p role="status" className="notice success">
              {t('added')} <Link to="/cart">{t('cart')} →</Link>
            </p>
          )}
          <div className="delivery-note">
            {t('cod')}
            <br />
            <span>{t('codNote')}</span>
          </div>
        </div>
      </div>
    </section>
  )
}
