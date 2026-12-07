export type Role = 'CUSTOMER' | 'ADMIN'
export type Money = number | string
export interface User {
  id: number
  email: string
  role: Role
}
export interface Token {
  accessToken: string
  user: User
}
export interface Page<T> {
  content: T[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  last: boolean
}
export interface Card {
  id: number
  name: string
  description: string | null
  categoryId: number | null
  minPrice: number | null
  maxPrice: number | null
  stockQuantity: number
  imageUrl: string | null
  active: boolean
  metadataRevision: number
}
export interface Variant {
  id: number
  productId: number
  sku: string
  price: number
  stockQuantity: number
  active: boolean
  currency: string | null
  valueIds: number[]
}
export interface Category {
  id: number
  slug: string
  name: string
  active: boolean
}
export interface Option {
  id: number
  code: string
  name: string
  values: { id: number; code: string; label: string }[]
}
export interface Detail {
  product: Card
  variants: Variant[]
  options: Option[]
  images: { id: number; variantId: number | null; url: string; position: number; cover: boolean }[]
}
export interface Address {
  id: number
  recipient: string
  phone: string
  province: string
  district: string
  ward: string
  line1: string
  defaultAddress: boolean
}
export interface Profile {
  displayName: string
  phone: string
  email: string
  role: Role
}
export interface CartItem {
  variantId: number
  productId: number
  name: string
  sku: string
  price: number
  quantity: number
  availableStock: number
  active: boolean
  imageUrl: string | null
}
export interface Cart {
  id: number
  revision: number
  items: CartItem[]
  totalAmount: Money
}
export type Status = 'CREATED' | 'CONFIRMED' | 'SHIPPED' | 'DELIVERED' | 'CANCELLED'
export interface Order {
  id: number
  status: Status
  totalAmount: Money
  createdAt: string
  currency?: string | null
  userId: number | null
  items?: {
    id: number
    productId: number
    variantId: number
    quantity: number
    unitPrice: number
    subtotal: number
  }[]
}
export interface Fulfillment {
  order: Order
  merchandiseAmount: Money
  shippingFee: Money | null
  payableAmount: Money | null
  currency: string | null
  address: Address | null
  codStatus: string | null
  lines: {
    id: number
    productId: number
    variantId: number
    name: string
    sku: string
    quantity: number
    unitPrice: string
    subtotal: string
  }[]
}
export interface History {
  id: number
  previousStatus: Status | null
  newStatus: Status
  changedAt: string
  reason: string | null
}
export interface Movement {
  id: number
  type: string
  quantityDelta: number
  stockBefore: number
  stockAfter: number
  reason: string | null
  createdAt: string
}
