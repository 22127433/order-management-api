import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState, type FormEvent } from 'react'
import { useTranslation } from 'react-i18next'
import { useParams } from 'react-router-dom'
import { api, json } from '../../api'
import type { Movement, Page, Variant } from '../../types'
import { Field, Notice, Pager } from '../../ui'

export function AdminInventoryPage() {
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
