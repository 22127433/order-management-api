import { useQuery } from '@tanstack/react-query'
import { type FormEvent } from 'react'
import { useTranslation } from 'react-i18next'
import { useSearchParams } from 'react-router-dom'
import { api } from '../api'
import type { Card, Category, Page } from '../types'
import { Empty, Loading, Notice, Pager, ProductArt, ProductCard } from '../ui'

export function CatalogPage() {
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
