import { useState } from 'react'
import { Link, useParams, useSearchParams } from 'react-router-dom'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { api, json } from '../api'
import { useAuth } from '../auth'
import { Empty, Loading, money, Notice, Pager, StatusBadge, localDateTime } from '../ui'
import type { Fulfillment, History, Order, Page, Status } from '../types'

export const statuses: Status[] = ['CREATED', 'CONFIRMED', 'SHIPPED', 'DELIVERED', 'CANCELLED']
export function Orders({ admin = false }: { admin?: boolean }) {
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
export function OrderDetail() {
  const { id } = useParams()
  const { user } = useAuth()
  const { t, i18n } = useTranslation()
  const [params] = useSearchParams()
  const client = useQueryClient()
  const [reason, setReason] = useState('')
  const detail = useQuery({
    queryKey: ['order', id, i18n.language],
    queryFn: () => api<Fulfillment>(`/api/orders/${id}/fulfillment?lang=${i18n.language}`),
  })
  const history = useQuery({
    queryKey: ['order-history', id],
    queryFn: () => api<Page<History>>(`/api/orders/${id}/status-history?size=100`),
  })
  const action = useMutation({
    mutationFn: (name: string) =>
      api(
        `/api/orders/${id}/${name}`,
        json('POST', reason.trim() ? { reason: reason.trim() } : undefined),
      ),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['order', id] })
      void client.invalidateQueries({ queryKey: ['orders'] })
      void client.invalidateQueries({ queryKey: ['order-history', id] })
    },
  })
  const collect = useMutation({
    mutationFn: () => api(`/api/admin/orders/${id}/cod/collect`, json('POST')),
    onSuccess: () => client.invalidateQueries({ queryKey: ['order', id] }),
  })
  if (detail.isPending) return <Loading />
  if (!detail.data) return <Notice error={detail.error} />
  const d = detail.data
  const o = d.order
  return (
    <section className="section">
      <Link className="back-link" to={user?.role === 'ADMIN' ? '/admin/orders' : '/orders'}>
        ← {t('orders')}
      </Link>
      {params.has('placed') && o.status === 'CREATED' && (
        <div className="notice success">
          <strong>{t('checkoutSuccess')}</strong>
          <p>{t('checkoutSuccessNote')}</p>
        </div>
      )}
      <div className="section-title">
        <h1>
          {t('order')} #{o.id}
        </h1>
        <StatusBadge status={o.status} />
      </div>
      <div className="checkout-grid">
        <div>
          <div className="panel">
            <h2>{t('products')}</h2>
            {d.lines?.map((item) => (
              <div className="cart-row" key={item.id}>
                <Link to={`/products/${item.productId}`}>
                  {item.name} · {item.sku}
                </Link>
                <span>× {item.quantity}</span>
                <strong>{d.currency === 'VND' ? money(item.subtotal) : item.subtotal}</strong>
              </div>
            ))}
          </div>
          <div className="panel">
            <h2>{t('history')}</h2>
            <Notice error={history.error} />
            <ol className="timeline">
              {history.data?.content.map((h) => (
                <li key={h.id}>
                  <StatusBadge status={h.newStatus} />
                  <time>{new Date(h.changedAt).toLocaleString()}</time>
                  {h.reason && <p>{h.reason}</p>}
                </li>
              ))}
            </ol>
          </div>
        </div>
        <aside>
          <div className="panel summary">
            <h2>{t('overview')}</h2>
            {d.currency !== 'VND' && <p>{t('legacy')}</p>}
            <div>
              <span>{t('subtotal')}</span>
              <strong>
                {d.currency === 'VND' ? money(d.merchandiseAmount) : String(d.merchandiseAmount)}
              </strong>
            </div>
            <div>
              <span>{t('shipping')}</span>
              <strong>{money(d.shippingFee)}</strong>
            </div>
            <div className="summary-total">
              <span>{t('total')}</span>
              <strong>{money(d.payableAmount)}</strong>
            </div>
            {d.codStatus && <StatusBadge status={d.codStatus} />}
            <small>{t('deliveredNote')}</small>
          </div>
          {d.address && (
            <div className="panel">
              <h2>{t('address')}</h2>
              <strong>{d.address.recipient}</strong>
              <p>
                {d.address.phone}
                <br />
                {d.address.line1}, {d.address.ward}, {d.address.district}, {d.address.province}
              </p>
            </div>
          )}
          <div className="panel">
            <textarea
              aria-label={t('reason')}
              placeholder={t('reason')}
              value={reason}
              maxLength={500}
              onChange={(e) => setReason(e.target.value)}
            />
            <div className="actions">
              {user?.role === 'ADMIN' && (
                <>
                  {o.status === 'CREATED' && (
                    <button
                      className="button"
                      disabled={action.isPending}
                      onClick={() => action.mutate('confirm')}
                    >
                      {t('confirm')}
                    </button>
                  )}
                  {o.status === 'CONFIRMED' && (
                    <button
                      className="button"
                      disabled={action.isPending}
                      onClick={() => action.mutate('ship')}
                    >
                      {t('ship')}
                    </button>
                  )}
                  {o.status === 'SHIPPED' && (
                    <button
                      className="button"
                      disabled={action.isPending}
                      onClick={() => action.mutate('deliver')}
                    >
                      {t('deliver')}
                    </button>
                  )}
                  {o.status === 'DELIVERED' && d.codStatus === 'UNCOLLECTED' && (
                    <button
                      className="button"
                      disabled={collect.isPending}
                      onClick={() => collect.mutate()}
                    >
                      {t('collect')}
                    </button>
                  )}
                </>
              )}
              {o.status === 'CREATED' && (
                <button
                  className="button secondary"
                  disabled={action.isPending}
                  onClick={() => {
                    if (window.confirm(t('cancelConfirm'))) action.mutate('cancel')
                  }}
                >
                  {t('cancel')}
                </button>
              )}
            </div>
            <Notice error={action.error || collect.error} />
          </div>
        </aside>
      </div>
    </section>
  )
}
