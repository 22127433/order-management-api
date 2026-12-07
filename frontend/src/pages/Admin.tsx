import { useState, type FormEvent } from 'react'
import { Link, useParams } from 'react-router-dom'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { api, json } from '../api'
import { Empty, Field, Loading, money, Notice, Pager, AuthorizedImage } from '../ui'
import type { Card, Category, Detail, Movement, Page, Variant, Money } from '../types'

export function AdminProducts() {
  const { t, i18n } = useTranslation()
  const [page, setPage] = useState(0)
  const [keyword, setKeyword] = useState('')
  const [active, setActive] = useState('')
  const client = useQueryClient()
  const products = useQuery({
    queryKey: ['admin-products', page, keyword, active, i18n.language],
    queryFn: () =>
      api<Page<Card>>(
        `/api/admin/catalog/products?page=${page}&keyword=${encodeURIComponent(keyword)}&lang=${i18n.language}${active ? `&active=${active}` : ''}`,
      ),
  })
  const create = useMutation({
    mutationFn: (form: FormData) =>
      api<{ id: number }>(
        '/api/products',
        json('POST', {
          name: form.get('name'),
          description: form.get('description'),
          price: Number(form.get('price')),
          stockQuantity: Number(form.get('stockQuantity')),
        }),
      ),
    onSuccess: () => client.invalidateQueries({ queryKey: ['admin-products'] }),
  })
  return (
    <section className="section">
      <span className="eyebrow">CATALOG MANAGEMENT</span>
      <h1>{t('products')}</h1>
      <div className="panel">
        <h2>{t('newProduct')}</h2>
        <form
          className="form-grid"
          onSubmit={(e) => {
            e.preventDefault()
            create.mutate(new FormData(e.currentTarget))
          }}
        >
          <Field label={t('name')}>
            <input name="name" required maxLength={120} />
          </Field>
          <Field label={t('description')}>
            <input name="description" maxLength={2000} />
          </Field>
          <Field label={t('price')}>
            <input name="price" type="number" min="1" step="1" required />
          </Field>
          <Field label={t('initialStock')}>
            <input
              name="stockQuantity"
              type="number"
              min="0"
              max="2147483647"
              defaultValue="0"
              required
            />
          </Field>
          <button className="button" disabled={create.isPending}>
            {t('newProduct')}
          </button>
          <Notice error={create.error} />
          {create.data && (
            <Link to={`/admin/products/${create.data.id}`}>
              {t('manage')} #{create.data.id} →
            </Link>
          )}
        </form>
      </div>
      <input
        className="search-input"
        aria-label={t('search')}
        placeholder={t('search')}
        value={keyword}
        onChange={(e) => {
          setKeyword(e.target.value)
          setPage(0)
        }}
      />
      <Notice error={products.error} />
      <select
        aria-label={t('status')}
        value={active}
        onChange={(e) => {
          setActive(e.target.value)
          setPage(0)
        }}
      >
        <option value="">{t('allStatus')}</option>
        <option value="true">{t('active')}</option>
        <option value="false">{t('inactive')}</option>
      </select>
      {products.isPending ? (
        <Loading />
      ) : products.data?.content.length ? (
        <div className="table-wrap panel">
          <table>
            <thead>
              <tr>
                <th>ID</th>
                <th>{t('name')}</th>
                <th>{t('price')}</th>
                <th>{t('inventory')}</th>
                <th>{t('status')}</th>
                <th />
              </tr>
            </thead>
            <tbody>
              {products.data.content.map((p) => (
                <tr key={p.id}>
                  <td>#{p.id}</td>
                  <td>{p.name}</td>
                  <td>{money(p.minPrice)}</td>
                  <td>{p.stockQuantity}</td>
                  <td>{t(p.active ? 'active' : 'inactive')}</td>
                  <td>
                    <Link to={`/admin/products/${p.id}`}>{t('manage')} →</Link>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : (
        <Empty />
      )}
      {products.data && <Pager data={products.data} onPage={setPage} />}
    </section>
  )
}
function VariantForm({
  variant,
  options,
  onSave,
}: {
  variant?: Variant
  options: Detail['options']
  onSave: (body: unknown) => void
}) {
  const { t } = useTranslation()
  function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    const f = new FormData(e.currentTarget)
    onSave({
      sku: f.get('sku'),
      price: Number(f.get('price')),
      active: f.has('active'),
      valueIds: options.map((o) => Number(f.get(`option-${o.id}`))),
    })
  }
  return (
    <form className="form-grid" onSubmit={submit}>
      <Field label={t('sku')}>
        <input
          name="sku"
          required
          maxLength={80}
          pattern="[A-Za-z0-9._-]+"
          defaultValue={variant?.sku}
        />
      </Field>
      <Field label={t('price')}>
        <input name="price" type="number" min="1" step="1" required defaultValue={variant?.price} />
      </Field>
      {options.map((o) => (
        <Field key={o.id} label={o.name}>
          <select
            name={`option-${o.id}`}
            required
            defaultValue={o.values.find((v) => variant?.valueIds.includes(v.id))?.id ?? ''}
          >
            <option value="">{t('select')}</option>
            {o.values.map((v) => (
              <option key={v.id} value={v.id}>
                {v.label}
              </option>
            ))}
          </select>
        </Field>
      ))}
      <label className="check">
        <input name="active" type="checkbox" defaultChecked={variant?.active ?? true} />
        {t('active')}
      </label>
      <button className="button secondary">{t(variant ? 'save' : 'addVariant')}</button>
    </form>
  )
}
export function AdminProduct() {
  const { id } = useParams()
  const { t } = useTranslation()
  const client = useQueryClient()
  const [lang, setLang] = useState('vi')
  const [option, setOption] = useState<number | null>(null)
  const product = useQuery({
    queryKey: ['admin-product', id, lang],
    queryFn: () => api<Detail>(`/api/admin/catalog/products/${id}?lang=${lang}`),
  })
  const cats = useQuery({
    queryKey: ['admin-categories'],
    queryFn: () => api<Category[]>('/api/admin/categories'),
  })
  const mutation = useMutation({
    mutationFn: ({
      path,
      body,
      method = 'POST',
    }: {
      path: string
      body?: unknown
      method?: string
    }) => api(path, json(method, body)),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['admin-product', id] })
      void client.invalidateQueries({ queryKey: ['admin-products'] })
    },
  })
  const upload = useMutation({
    mutationFn: (f: FormData) =>
      api(`/api/admin/catalog/products/${id}/images`, { method: 'POST', body: f }),
    onSuccess: () => client.invalidateQueries({ queryKey: ['admin-product', id] }),
  })
  if (product.isPending) return <Loading />
  if (!product.data) return <Notice error={product.error} />
  const d = product.data
  return (
    <section className="section">
      <Link className="back-link" to="/admin/products">
        ← {t('products')}
      </Link>
      <div className="section-title">
        <h1>{d.product.name}</h1>
        <button
          className="button secondary"
          disabled={mutation.isPending}
          onClick={() =>
            mutation.mutate({
              path: `/api/products/${id}/availability`,
              method: 'PATCH',
              body: { active: !d.product.active },
            })
          }
        >
          {t(d.product.active ? 'deactivate' : 'activate')}
        </button>
      </div>
      <Notice error={mutation.error || upload.error} />
      <div className="panel">
        <div className="section-title">
          <h2>{t('description')}</h2>
          <select aria-label="Language" value={lang} onChange={(e) => setLang(e.target.value)}>
            <option value="vi">Tiếng Việt</option>
            <option value="en">English</option>
          </select>
        </div>
        <form
          key={lang + d.product.metadataRevision}
          className="form-grid"
          onSubmit={(e) => {
            e.preventDefault()
            const f = new FormData(e.currentTarget)
            mutation.mutate({
              path: `/api/admin/catalog/products/${id}/translations/${lang}`,
              method: 'PUT',
              body: {
                name: f.get('name'),
                description: f.get('description'),
                expectedMetadataRevision: d.product.metadataRevision,
              },
            })
          }}
        >
          <Field label={t('name')}>
            <input name="name" defaultValue={d.product.name} required maxLength={120} />
          </Field>
          <Field label={t('description')}>
            <textarea
              name="description"
              defaultValue={d.product.description ?? ''}
              maxLength={2000}
            />
          </Field>
          <button className="button" disabled={mutation.isPending}>
            {t('save')}
          </button>
        </form>
        <form
          className="inline-form"
          onSubmit={(e) => {
            e.preventDefault()
            const f = new FormData(e.currentTarget)
            mutation.mutate({
              path: `/api/admin/catalog/products/${id}/category`,
              method: 'PATCH',
              body: {
                categoryId: f.get('categoryId') ? Number(f.get('categoryId')) : null,
                expectedMetadataRevision: d.product.metadataRevision,
              },
            })
          }}
        >
          <select
            name="categoryId"
            aria-label={t('category')}
            defaultValue={d.product.categoryId ?? ''}
          >
            <option value="">{t('all')}</option>
            {cats.data?.map((c) => (
              <option key={c.id} value={c.id}>
                {c.name}
              </option>
            ))}
          </select>
          <button className="button secondary" disabled={mutation.isPending}>
            {t('save')}
          </button>
        </form>
      </div>
      <div className="panel">
        <h2>{t('option')}</h2>
        {d.options.map((o) => (
          <div className="option-summary" key={o.id}>
            <strong>{o.name}</strong> · {o.values.map((v) => v.label).join(', ')}{' '}
            <button className="text-button" onClick={() => setOption(o.id)}>
              + {t('optionValue')}
            </button>
          </div>
        ))}
        <form
          className="form-grid"
          onSubmit={(e) => {
            e.preventDefault()
            mutation.mutate({
              path: `/api/admin/catalog/products/${id}/options`,
              body: Object.fromEntries(new FormData(e.currentTarget)),
            })
          }}
        >
          <Field label="Code">
            <input name="code" pattern="[a-z0-9-]+" required maxLength={50} />
          </Field>
          <Field label={t('vi')}>
            <input name="nameVi" required maxLength={100} />
          </Field>
          <Field label={t('en')}>
            <input name="nameEn" maxLength={100} />
          </Field>
          <button className="button secondary" disabled={mutation.isPending}>
            + {t('option')}
          </button>
        </form>
        {option && (
          <form
            className="form-grid"
            onSubmit={(e) => {
              e.preventDefault()
              mutation.mutate({
                path: `/api/admin/catalog/products/${id}/options/${option}/values`,
                body: Object.fromEntries(new FormData(e.currentTarget)),
              })
            }}
          >
            <Field label="Code">
              <input name="code" pattern="[a-z0-9-]+" required maxLength={50} />
            </Field>
            <Field label={t('vi')}>
              <input name="labelVi" required maxLength={100} />
            </Field>
            <Field label={t('en')}>
              <input name="labelEn" maxLength={100} />
            </Field>
            <button className="button secondary" disabled={mutation.isPending}>
              + {t('optionValue')}
            </button>
          </form>
        )}
      </div>
      <div className="panel">
        <h2>{t('variant')}</h2>
        {d.variants.map((v) => (
          <div className="variant-admin" key={v.id}>
            <div className="section-title">
              <h3>
                {v.sku} · {v.stockQuantity}
                {!v.currency && <small> · {t('confirmVnd')}</small>}
              </h3>
              <Link to={`/admin/inventory/${v.id}`}>{t('inventory')} →</Link>
            </div>
            <VariantForm
              key={`${v.id}-${v.price}-${v.currency}`}
              variant={v}
              options={d.options}
              onSave={(body) =>
                mutation.mutate({
                  path: `/api/admin/catalog/products/${id}/variants/${v.id}`,
                  method: 'PUT',
                  body,
                })
              }
            />
          </div>
        ))}
        <h3>{t('addVariant')}</h3>
        <VariantForm
          options={d.options}
          onSave={(body) =>
            mutation.mutate({ path: `/api/admin/catalog/products/${id}/variants`, body })
          }
        />
      </div>
      <div className="panel">
        <h2>{t('image')}</h2>
        <div className="thumbnails admin-images">
          {d.images.map((img) => (
            <div key={img.id}>
              <AuthorizedImage url={img.url} alt={t('image')} />
              <button
                className="text-button"
                disabled={mutation.isPending}
                onClick={() =>
                  mutation.mutate({
                    path: `/api/admin/catalog/products/${id}/images/${img.id}`,
                    method: 'DELETE',
                  })
                }
              >
                {t('remove')}
              </button>
              <button
                className="text-button"
                disabled={mutation.isPending}
                onClick={() =>
                  mutation.mutate({
                    path: `/api/admin/catalog/products/${id}/images/${img.id}`,
                    method: 'PATCH',
                    body: { position: img.position, cover: true },
                  })
                }
              >
                {t('cover')}
              </button>
            </div>
          ))}
        </div>
        <form
          className="inline-form"
          onSubmit={(e) => {
            e.preventDefault()
            upload.mutate(new FormData(e.currentTarget))
          }}
        >
          <input
            type="file"
            name="file"
            accept="image/png,image/jpeg,image/webp"
            required
            aria-label={t('image')}
          />
          <select name="variantId" aria-label={t('variant')}>
            <option value="">{t('products')}</option>
            {d.variants.map((v) => (
              <option key={v.id} value={v.id}>
                {v.sku}
              </option>
            ))}
          </select>
          <button className="button secondary" disabled={upload.isPending || d.images.length >= 10}>
            {t('upload')}
          </button>
        </form>
      </div>
    </section>
  )
}
export function AdminCategories() {
  const { t } = useTranslation()
  const client = useQueryClient()
  const categories = useQuery({
    queryKey: ['admin-categories'],
    queryFn: () => api<Category[]>('/api/admin/categories'),
  })
  const english = useQuery({
    queryKey: ['admin-categories', 'en'],
    queryFn: () => api<Category[]>('/api/admin/categories?lang=en'),
  })
  const mutation = useMutation({
    mutationFn: (f: FormData) =>
      api(
        `/api/admin/categories${f.get('id') ? `/${f.get('id')}` : ''}`,
        json(f.get('id') ? 'PUT' : 'POST', {
          slug: f.get('slug'),
          nameVi: f.get('nameVi'),
          nameEn: f.get('nameEn'),
          active: f.has('active'),
        }),
      ),
    onSuccess: () => client.invalidateQueries({ queryKey: ['admin-categories'] }),
  })
  if (categories.isPending || english.isPending) return <Loading />
  if (categories.error || english.error) return <Notice error={categories.error || english.error} />
  return (
    <section className="section narrow">
      <h1>{t('categories')}</h1>
      <Notice error={categories.error || mutation.error} />
      {[...(categories.data ?? []), null].map((c) => (
        <form
          className="panel form-grid"
          key={c?.id ?? 'new'}
          onSubmit={(e) => {
            e.preventDefault()
            mutation.mutate(new FormData(e.currentTarget))
          }}
        >
          {c && <input type="hidden" name="id" value={c.id} />}
          <Field label={t('categorySlug')}>
            <input
              name="slug"
              defaultValue={c?.slug}
              required
              maxLength={100}
              pattern="[a-z0-9]+(-[a-z0-9]+)*"
            />
          </Field>
          <Field label={t('vi')}>
            <input name="nameVi" defaultValue={c?.name} required maxLength={120} />
          </Field>
          <Field label={t('en')}>
            <input
              name="nameEn"
              maxLength={120}
              defaultValue={c ? english.data?.find((value) => value.id === c.id)?.name : ''}
            />
          </Field>
          <label className="check">
            <input type="checkbox" name="active" defaultChecked={c?.active ?? true} />
            {t('active')}
          </label>
          <button className="button" disabled={mutation.isPending}>
            {t('save')}
          </button>
        </form>
      ))}
    </section>
  )
}
export function AdminInventory() {
  const { id } = useParams()
  const { t } = useTranslation()
  const client = useQueryClient()
  const [page, setPage] = useState(0)
  const variant = useQuery({
    queryKey: ['variant', id],
    queryFn: () => api<Variant>(`/api/admin/variants/${id}`),
  })
  const movements = useQuery({
    queryKey: ['movements', id, page],
    queryFn: () => api<Page<Movement>>(`/api/admin/variants/${id}/stock-movements?page=${page}`),
  })
  const reconciliation = useQuery({
    queryKey: ['reconciliation', id],
    queryFn: () =>
      api<{
        status: string
        currentStock: number
        movementCount: number
        chainBreaks: number
        invalidBalances: number
      }>(`/api/admin/variants/${id}/stock-reconciliation`),
  })
  const [key, setKey] = useState(() => crypto.randomUUID())
  const [attempt, setAttempt] = useState<{ operation: string; body: unknown } | null>(null)
  const mutation = useMutation({
    mutationFn: ({ operation, body }: { operation: string; body: unknown }) =>
      api(`/api/admin/variants/${id}/${operation}`, json('POST', body, key)),
    onSuccess: () => {
      setAttempt(null)
      setKey(crypto.randomUUID())
      void client.invalidateQueries({ queryKey: ['variant', id] })
      void client.invalidateQueries({ queryKey: ['movements', id] })
      void client.invalidateQueries({ queryKey: ['reconciliation', id] })
    },
  })
  function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    const f = new FormData(e.currentTarget)
    const value = attempt ?? {
      operation: String(f.get('operation')),
      body:
        f.get('operation') === 'restock'
          ? { quantity: Number(f.get('delta')), reason: f.get('reason') }
          : { delta: Number(f.get('delta')), reason: f.get('reason') },
    }
    setAttempt(value)
    mutation.mutate(value)
  }
  return (
    <section className="section">
      <h1>
        {t('inventory')} · {variant.data?.sku ?? `#${id}`}
      </h1>
      <Notice error={variant.error || movements.error || reconciliation.error} />
      <div className="checkout-grid">
        <div className="panel">
          <h2>{t('adjustment')}</h2>
          <form className="form-grid" onSubmit={submit}>
            <Field label={t('select')}>
              <select name="operation" disabled={!!attempt}>
                <option value="adjust-stock">{t('adjustment')}</option>
                <option value="restock">{t('restock')}</option>
              </select>
            </Field>
            <Field label={t('delta')}>
              <input
                name="delta"
                type="number"
                required
                step="1"
                min="-2147483648"
                max="2147483647"
                disabled={!!attempt}
              />
            </Field>
            <Field label={t('reason')}>
              <input name="reason" required maxLength={500} disabled={!!attempt} />
            </Field>
            <button className="button" disabled={mutation.isPending}>
              {t(attempt && mutation.isError ? 'retry' : 'save')}
            </button>
            <Notice error={mutation.error} />
            {mutation.isError && (
              <button
                type="button"
                className="text-button"
                onClick={() => {
                  setAttempt(null)
                  setKey(crypto.randomUUID())
                  mutation.reset()
                }}
              >
                {t('back')}
              </button>
            )}
          </form>
        </div>
        <div className="panel">
          <h2>{t('reconcile')}</h2>
          {reconciliation.data && (
            <dl className="diagnostics">
              <dt>{t('inventory')}</dt>
              <dd>{reconciliation.data.currentStock}</dd>
              <dt>{t('movements')}</dt>
              <dd>{reconciliation.data.movementCount}</dd>
              <dt>{t('status')}</dt>
              <dd>{reconciliation.data.status}</dd>
              <dt>Chain breaks</dt>
              <dd>{reconciliation.data.chainBreaks}</dd>
              <dt>Invalid balances</dt>
              <dd>{reconciliation.data.invalidBalances}</dd>
            </dl>
          )}
        </div>
      </div>
      <h2>{t('movements')}</h2>
      <div className="table-wrap panel">
        <table>
          <thead>
            <tr>
              <th>{t('created')}</th>
              <th>{t('status')}</th>
              <th>Δ</th>
              <th>{t('inventory')}</th>
              <th>{t('reason')}</th>
            </tr>
          </thead>
          <tbody>
            {movements.data?.content.map((m) => (
              <tr key={m.id}>
                <td>{new Date(m.createdAt).toLocaleString()}</td>
                <td>{m.type}</td>
                <td>{m.quantityDelta}</td>
                <td>
                  {m.stockBefore} → {m.stockAfter}
                </td>
                <td>{m.reason}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {movements.data && <Pager data={movements.data} onPage={setPage} />}
    </section>
  )
}
export function AdminReports() {
  const { t } = useTranslation()
  const [period, setPeriod] = useState({
    from: new Date(Date.now() - 29 * 86400000).toISOString().slice(0, 10),
    to: new Date().toISOString().slice(0, 10),
  })
  const [threshold, setThreshold] = useState(10)
  const summary = useQuery({
    queryKey: ['shop-reports', period],
    queryFn: () =>
      api<{
        deliveredOrderValue: Money
        collectedCodAmount: Money
        uncollectedCodAmount: Money
        deliveredOrders: number
      }>(`/api/admin/shop-reports/summary?${new URLSearchParams(period)}`),
  })
  const low = useQuery({
    queryKey: ['shop-low-stock', threshold],
    queryFn: () => api<Variant[]>(`/api/admin/shop-reports/low-stock?threshold=${threshold}`),
  })
  return (
    <section className="section">
      <span className="eyebrow">STORE INSIGHTS · VND</span>
      <h1>{t('reports')}</h1>
      <p className="muted">{t('reportBasis')}</p>
      <form
        className="filters"
        onSubmit={(e) => {
          e.preventDefault()
          const f = new FormData(e.currentTarget)
          setPeriod({ from: String(f.get('from')), to: String(f.get('to')) })
        }}
      >
        <Field label={t('start')}>
          <input name="from" type="date" required defaultValue={period.from} />
        </Field>
        <Field label={t('end')}>
          <input name="to" type="date" required defaultValue={period.to} />
        </Field>
        <button className="button">{t('filter')}</button>
      </form>
      <Notice error={summary.error || low.error} />
      {summary.isPending && <Loading />}
      <div className="stat-grid">
        {summary.data && (
          <>
            <div className="panel">
              <span>{t('DELIVERED')}</span>
              <strong>{summary.data.deliveredOrders}</strong>
            </div>
            <div className="panel">
              <span>{t('sales')}</span>
              <strong>{money(summary.data.deliveredOrderValue)}</strong>
            </div>
            <div className="panel">
              <span>{t('COLLECTED')}</span>
              <strong>{money(summary.data.collectedCodAmount)}</strong>
            </div>
            <div className="panel">
              <span>{t('UNCOLLECTED')}</span>
              <strong>{money(summary.data.uncollectedCodAmount)}</strong>
            </div>
          </>
        )}
      </div>
      <h2>{t('lowStock')}</h2>
      <form
        className="inline-form"
        onSubmit={(e) => {
          e.preventDefault()
          setThreshold(Number(new FormData(e.currentTarget).get('threshold')))
        }}
      >
        <Field label={t('quantity')}>
          <input
            name="threshold"
            type="number"
            min="0"
            max="2147483647"
            required
            defaultValue={threshold}
          />
        </Field>
        <button className="button secondary">{t('filter')}</button>
      </form>
      {low.isPending && <Loading />}
      {low.data?.length === 0 && <Empty />}
      <div className="table-wrap panel">
        <table>
          <thead>
            <tr>
              <th>{t('sku')}</th>
              <th>{t('price')}</th>
              <th>{t('inventory')}</th>
              <th />
            </tr>
          </thead>
          <tbody>
            {low.data?.map((v) => (
              <tr key={v.id}>
                <td>{v.sku}</td>
                <td>{money(v.price)}</td>
                <td>{v.stockQuantity}</td>
                <td>
                  <Link to={`/admin/inventory/${v.id}`}>{t('manage')} →</Link>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </section>
  )
}
