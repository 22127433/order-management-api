import { useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Link, useSearchParams } from 'react-router-dom'
import { api } from '../api'
import type { Order, Page, Status } from '../types'
import { Empty, Loading, localDateTime, money, Notice, Pager, StatusBadge } from '../ui'

const statuses: Status[] = ['CREATED', 'CONFIRMED', 'SHIPPED', 'DELIVERED', 'CANCELLED']
export function OrdersPage({ admin = false }: { admin?: boolean }) {
  const { t } = useTranslation()
  const [params, setParams] = useSearchParams()
  const query = params.toString()
  const orders = useQuery({
    queryKey: ['orders', query],
    queryFn: () => api<Page<Order>>(`/api/orders?${query}`),
  })
  return (
    <section className="section">
      <span className="eyebrow">{admin ? 'STORE OPERATIONS' : 'YOUR PURCHASES'}</span>
      <h1>{t(admin ? 'orders' : 'orderTitle')}</h1>
      <form
        className="filters"
        key={query}
        onSubmit={(e) => {
          e.preventDefault()
          const form = new FormData(e.currentTarget)
          const next = new URLSearchParams()
          form.forEach((v, k) => {
            if (v)
              next.set(
                k,
                k === 'from' || k === 'to' ? new Date(String(v)).toISOString() : String(v),
              )
          })
          setParams(next)
        }}
      >
        <select name="status" aria-label={t('status')} defaultValue={params.get('status') ?? ''}>
          <option value="">{t('allStatus')}</option>
          {statuses.map((s) => (
            <option key={s} value={s}>
              {t(s)}
            </option>
          ))}
        </select>
        <label>
          {t('start')}
          <input
            name="from"
            type="datetime-local"
            defaultValue={localDateTime(params.get('from'))}
          />
        </label>
        <label>
          {t('end')}
          <input name="to" type="datetime-local" defaultValue={localDateTime(params.get('to'))} />
        </label>
        <button className="button" type="submit">
          {t('filter')}
        </button>
      </form>
      <Notice error={orders.error} />
      {orders.isPending ? (
        <Loading />
      ) : orders.data?.content.length ? (
        <div className="table-wrap panel">
          <table>
            <thead>
              <tr>
                <th>{t('order')}</th>
                <th>{t('created')}</th>
                <th>{t('status')}</th>
                <th>{t('subtotal')}</th>
                <th />
              </tr>
            </thead>
            <tbody>
              {orders.data.content.map((o) => (
                <tr key={o.id}>
                  <td>#{o.id}</td>
                  <td>{new Date(o.createdAt).toLocaleString()}</td>
                  <td>
                    <StatusBadge status={o.status} />
                  </td>
                  <td>
                    {o.currency === 'VND' ? money(o.totalAmount) : o.totalAmount.toLocaleString()}{' '}
                    <small>{o.currency ?? '?'}</small>
                  </td>
                  <td>
                    <Link to={`${admin ? '/admin' : ''}/orders/${o.id}`}>{t('detail')} →</Link>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
          <small>
            † {t('legacy')} / VND: {t('detail')}
          </small>
        </div>
      ) : (
        <Empty />
      )}
      {orders.data && (
        <Pager
          data={orders.data}
          onPage={(page) => {
            const next = new URLSearchParams(params)
            next.set('page', String(page))
            setParams(next)
          }}
        />
      )}
    </section>
  )
}
