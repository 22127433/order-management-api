import { useTranslation } from 'react-i18next'
import { useEffect, useState, type ReactNode } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { api, ApiFailure } from './api'
import type { Card, Page, Money } from './types'

function wholeVnd(value: Money): bigint {
  const text = String(value)
  if (!/^\d+(\.0+)?$/.test(text) || (typeof value === 'number' && !Number.isSafeInteger(value)))
    throw new Error('Expected an exact whole VND amount')
  return BigInt(text.replace(/\.0+$/, ''))
}
export function addMoney(a: Money, b: Money) {
  return (wholeVnd(a) + wholeVnd(b)).toString()
}
export function multiplyMoney(value: Money, quantity: number) {
  return (wholeVnd(value) * BigInt(quantity)).toString()
}
export function money(value: Money | null | undefined) {
  if (value == null) return '—'
  try {
    return new Intl.NumberFormat('vi-VN', {
      style: 'currency',
      currency: 'VND',
      maximumFractionDigits: 0,
    }).format(wholeVnd(value))
  } catch {
    return '—'
  }
}
export function localDateTime(value: string | null) {
  if (!value) return ''
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return ''
  return new Date(date.getTime() - date.getTimezoneOffset() * 60000).toISOString().slice(0, 16)
}
export function AuthorizedImage({ url, alt }: { url: string; alt: string }) {
  const { data, error } = useQuery({
    queryKey: ['admin-image', url],
    queryFn: () => api<Blob>(url, {}, false, 'blob'),
  })
  const [source, setSource] = useState('')
  useEffect(() => {
    if (!data) return
    const object = URL.createObjectURL(data)
    setSource(object)
    return () => URL.revokeObjectURL(object)
  }, [data])
  if (error)
    return (
      <span role="img" aria-label={alt}>
        —
      </span>
    )
  return source ? <img src={source} alt={alt} /> : <span aria-busy="true">…</span>
}
export function Notice({ error }: { error: unknown }) {
  const { t } = useTranslation()
  if (!error) return null
  return (
    <div role="alert" className="notice error">
      {error instanceof ApiFailure ? error.message : t('error')}
      {error instanceof ApiFailure &&
        error.payload.fieldErrors?.map((e, i) => (
          <div key={i}>
            {e.field}: {e.message}
          </div>
        ))}
    </div>
  )
}
export function Loading() {
  const { t } = useTranslation()
  return (
    <div className="loading" role="status">
      {t('loading')}
    </div>
  )
}
export function Empty({ children }: { children?: ReactNode }) {
  const { t } = useTranslation()
  return <div className="empty">{children ?? t('empty')}</div>
}
export function Pager({ data, onPage }: { data: Page<unknown>; onPage: (page: number) => void }) {
  const { t } = useTranslation()
  return (
    <div className="pager">
      <button
        className="button secondary"
        disabled={data.page === 0}
        onClick={() => onPage(data.page - 1)}
      >
        {t('previous')}
      </button>
      <span>
        {data.page + 1} / {Math.max(1, data.totalPages)} · {data.totalElements}
      </span>
      <button
        className="button secondary"
        disabled={data.last}
        onClick={() => onPage(data.page + 1)}
      >
        {t('next')}
      </button>
    </div>
  )
}
export function ProductArt({ small = false }: { small?: boolean }) {
  return (
    <svg
      className={small ? 'product-art small' : 'product-art'}
      viewBox="0 0 400 260"
      fill="none"
      aria-hidden="true"
    >
      <ellipse cx="200" cy="211" rx="154" ry="18" fill="#142620" opacity=".09" />
      <g transform="translate(37 58) rotate(-9 160 80)">
        <rect width="326" height="137" rx="14" fill="#243d34" />
        <rect x="8" y="8" width="310" height="117" rx="10" fill="#eee9db" />
        {Array.from({ length: 48 }, (_, i) => (
          <rect
            key={i}
            x={17 + (i % 12) * 24.5}
            y={17 + Math.floor(i / 12) * 23}
            width="20"
            height="18"
            rx="3"
            fill={i === 0 || i === 11 ? '#d4e786' : '#fffdf7'}
            stroke="#d3d0c5"
          />
        ))}
        <rect x="91" y="110" width="142" height="9" rx="3" fill="#b6bbac" />
      </g>
      <circle cx="333" cy="43" r="22" fill="#d4e786" />
      <path d="M324 43h18m-9-9v18" stroke="#243d34" strokeWidth="2" />
    </svg>
  )
}
export function ProductCard({ product }: { product: Card }) {
  const { t } = useTranslation()
  const [failedImage, setFailedImage] = useState<string | null>(null)
  return (
    <Link className="product-card" to={`/products/${product.id}`}>
      <div className="product-photo">
        {product.imageUrl && failedImage !== product.imageUrl ? (
          <img
            src={product.imageUrl}
            alt={product.name}
            loading="lazy"
            onError={() => setFailedImage(product.imageUrl)}
          />
        ) : (
          <ProductArt small />
        )}
        <span className="product-arrow" aria-hidden="true">
          ↗
        </span>
        {product.stockQuantity === 0 && <span className="stock-label">{t('soldOut')}</span>}
      </div>
      <div className="product-meta">
        <span className="eyebrow">TECHNEST ESSENTIALS</span>
        <h3>{product.name}</h3>
        <p>
          {product.minPrice !== product.maxPrice && `${t('from')} `}
          {money(product.minPrice)}
        </p>
      </div>
    </Link>
  )
}
export function StatusBadge({ status }: { status: string }) {
  const { t } = useTranslation()
  return <span className={`status status-${status.toLowerCase()}`}>{t(status)}</span>
}
export function Field({ label, children }: { label: string; children: ReactNode }) {
  return (
    <label className="field">
      <span>{label}</span>
      {children}
    </label>
  )
}
