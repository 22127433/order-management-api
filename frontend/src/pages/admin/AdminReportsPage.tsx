import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link } from 'react-router-dom'
import { api } from '../../api'
import type { Money, Variant } from '../../types'
import { Empty, Field, Loading, money, Notice } from '../../ui'

export function AdminReportsPage() {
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
