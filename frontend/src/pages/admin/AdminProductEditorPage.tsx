import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState, type FormEvent } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useParams } from 'react-router-dom'
import { api, json } from '../../api'
import type { Category, Detail, Variant } from '../../types'
import { AuthorizedImage, Field, Loading, Notice } from '../../ui'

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

export function AdminProductEditorPage() {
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
