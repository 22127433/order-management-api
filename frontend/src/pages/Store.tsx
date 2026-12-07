import { useState, type FormEvent } from 'react'
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { api, json } from '../api'
import { useAuth } from '../auth'
import { Empty, Loading, money, Notice, Pager, ProductArt, ProductCard } from '../ui'
import type { Card, Category, Detail, Page } from '../types'

export function Store() {
  const { t, i18n } = useTranslation()
  const [params, setParams] = useSearchParams()
  const catalogParams = new URLSearchParams(params)
  if (!catalogParams.has('sort')) catalogParams.set('sort', 'id,desc')
  const query = catalogParams.toString()
  const { data, error, isPending } = useQuery({
    queryKey: ['catalog', query, i18n.language],
    queryFn: () => api<Page<Card>>(`/api/catalog/products?${query}&lang=${i18n.language}`),
  })
  const categories = useQuery({
    queryKey: ['categories', i18n.language],
    queryFn: () => api<Category[]>(`/api/categories?lang=${i18n.language}`),
  })
  function filter(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    const form = new FormData(e.currentTarget)
    const next = new URLSearchParams()
    form.forEach((value, key) => {
      if (value) next.set(key, String(value))
    })
    setParams(next)
  }
  return (
    <>
      <section className="hero">
        <div>
          <span className="eyebrow">{t('heroTag')}</span>
          <h1>{t('heroTitle')}</h1>
          <p>{t('heroText')}</p>
          <a className="button lime" href="#collection">
            {t('heroAction')} <span>↗</span>
          </a>
          <div className="hero-caption">
            <span>DAILY ESSENTIALS</span>
            <span className="hero-line" /> <span>THE EVERYDAY COLLECTION</span>
          </div>
        </div>
        <div className="hero-visual">
          <span className="floating-note">
            MEET YOUR NEW
            <br />
            DESK COMPANION.
          </span>
          <ProductArt />
          <div className="visual-caption">
            <span>Thoughtfully selected.</span>
            <strong>Made for your flow.</strong>
          </div>
        </div>
      </section>
      <section id="collection" className="section">
        <div className="section-title">
          <div>
            <span className="eyebrow">THE COLLECTION</span>
            <h2>{t('catalog')}</h2>
            <p>{t('catalogText')}</p>
          </div>
          <span className="count-label">{data?.totalElements ?? '—'} ESSENTIALS</span>
        </div>
        <form className="filters" onSubmit={filter} key={query}>
          <input
            aria-label={t('search')}
            name="keyword"
            placeholder={t('search')}
            defaultValue={params.get('keyword') ?? ''}
          />
          <select
            aria-label={t('category')}
            name="category"
            defaultValue={params.get('category') ?? ''}
          >
            <option value="">{t('all')}</option>
            {categories.data?.map((c) => (
              <option key={c.id} value={c.id}>
                {c.name}
              </option>
            ))}
          </select>
          <input
            aria-label={t('min')}
            type="number"
            min="0"
            name="minPrice"
            placeholder={t('min')}
            defaultValue={params.get('minPrice') ?? ''}
          />
          <input
            aria-label={t('max')}
            type="number"
            min="0"
            name="maxPrice"
            placeholder={t('max')}
            defaultValue={params.get('maxPrice') ?? ''}
          />
          <select name="sort" aria-label={t('sort')} defaultValue={params.get('sort') ?? 'id,desc'}>
            <option value="id,desc">{t('newest')}</option>
            <option value="price,asc">{t('priceAsc')}</option>
            <option value="price,desc">{t('priceDesc')}</option>
          </select>
          <label className="check">
            <input
              type="checkbox"
              name="inStock"
              value="true"
              defaultChecked={params.get('inStock') === 'true'}
            />
            {t('inStock')}
          </label>
          <button className="button" type="submit">
            {t('filter')}
          </button>
        </form>
        <Notice error={error} />
        {isPending ? (
          <Loading />
        ) : data?.content.length ? (
          <div className="product-grid">
            {data.content.map((p) => (
              <ProductCard key={p.id} product={p} />
            ))}
          </div>
        ) : (
          <Empty />
        )}
        {data && (
          <Pager
            data={data}
            onPage={(page) => {
              const next = new URLSearchParams(params)
              next.set('page', String(page))
              setParams(next)
            }}
          />
        )}
      </section>
    </>
  )
}
export function ProductDetail() {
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
