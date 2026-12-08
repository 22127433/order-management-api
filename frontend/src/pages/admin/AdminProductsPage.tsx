import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link } from 'react-router-dom'
import { api, json } from '../../api'
import type { Card, Page } from '../../types'
import { Empty, Field, Loading, money, Notice, Pager } from '../../ui'

export function AdminProductsPage() {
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
