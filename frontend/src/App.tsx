import { useMutation, useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Link, NavLink, Outlet, Route, Routes } from 'react-router-dom'
import { api } from './api'
import { Protected, useAuth } from './auth'
import { AdminCategoriesPage } from './pages/admin/AdminCategoriesPage'
import { AdminInventoryPage } from './pages/admin/AdminInventoryPage'
import { AdminProductEditorPage } from './pages/admin/AdminProductEditorPage'
import { AdminProductsPage } from './pages/admin/AdminProductsPage'
import { AdminReportsPage } from './pages/admin/AdminReportsPage'
import { AuthPage } from './pages/AuthPage'
import { CatalogPage } from './pages/CatalogPage'
import { AccountPage } from './pages/customer/AccountPage'
import { CartPage } from './pages/customer/CartPage'
import { CheckoutPage } from './pages/customer/CheckoutPage'
import { OrderDetailPage } from './pages/OrderDetailPage'
import { OrdersPage } from './pages/OrdersPage'
import { ProductDetailPage } from './pages/ProductDetailPage'
import type { Cart } from './types'
import { Notice } from './ui'

function Layout() {
  const { t, i18n } = useTranslation()
  const { user, logout } = useAuth()
  const signOut = useMutation({ mutationFn: logout })
  const cart = useQuery({
    queryKey: ['cart'],
    queryFn: () => api<Cart>('/api/cart'),
    enabled: !!user && user.role === 'CUSTOMER',
  })
  function language() {
    const next = i18n.language === 'vi' ? 'en' : 'vi'
    void i18n.changeLanguage(next)
    localStorage.setItem('language', next)
    document.documentElement.lang = next
  }
  return (
    <>
      <a className="skip-link" href="#main">
        Skip to content
      </a>
      <div className="announcement">
        THOUGHTFUL TECH. EVERYDAY JOY. <span>VIETNAM · VND</span>
      </div>
      <header>
        <div className="header-inner">
          <Link to="/" className="logo" aria-label="TechNest home">
            tech<span>nest</span>
            <i>↗</i>
          </Link>
          <nav aria-label="Main">
            <NavLink to="/">{t('shop')}</NavLink>
            {user && (
              <>
                <NavLink to="/orders">{t('orders')}</NavLink>
                <NavLink to="/account">{t('account')}</NavLink>
              </>
            )}
            {user?.role === 'ADMIN' && <NavLink to="/admin">{t('admin')}</NavLink>}
          </nav>
          <div className="header-actions">
            <button className="language" onClick={language} aria-label="Change language">
              {i18n.language === 'vi' ? 'VI / EN' : 'EN / VI'}
            </button>
            {user ? (
              <button
                className="text-button"
                disabled={signOut.isPending}
                onClick={() => {
                  signOut.mutate()
                }}
              >
                {t('logout')}
              </button>
            ) : (
              <Link to="/login">{t('login')}</Link>
            )}
            <Link className="cart-link" to="/cart" aria-label={t('cart')}>
              <svg width="21" height="23" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                <path
                  d="M5 7h14l1 15H4L5 7Zm3 1V5a4 4 0 0 1 8 0v3"
                  stroke="currentColor"
                  strokeWidth="1.5"
                />
              </svg>
              <span>{cart.data?.items.reduce((sum, item) => sum + item.quantity, 0) ?? 0}</span>
            </Link>
          </div>
        </div>
      </header>
      <main id="main">
        {signOut.error && <Notice error={signOut.error} />}
        <Outlet />
      </main>
      <footer>
        <div className="footer-top">
          <Link className="logo" to="/">
            tech<span>nest</span>
            <i>↗</i>
          </Link>
          <p>{t('footer')}</p>
          <span>DESIGNED FOR YOUR FLOW.</span>
        </div>
        <div className="footer-bottom">
          <span>© {new Date().getFullYear()} TechNest</span>
          <span>{t('portfolio')}</span>
        </div>
      </footer>
    </>
  )
}

function AdminLayout() {
  const { t } = useTranslation()
  return (
    <>
      <div className="admin-nav">
        <span>TECHNEST / ADMIN</span>
        <NavLink to="/admin" end>
          {t('reports')}
        </NavLink>
        <NavLink to="/admin/products">{t('products')}</NavLink>
        <NavLink to="/admin/categories">{t('categories')}</NavLink>
        <NavLink to="/admin/orders">{t('orders')}</NavLink>
      </div>
      <Outlet />
    </>
  )
}

export function App() {
  return (
    <Routes>
      <Route element={<Layout />}>
        <Route index element={<CatalogPage />} />
        <Route path="products/:id" element={<ProductDetailPage />} />
        <Route path="login" element={<AuthPage />} />
        <Route path="register" element={<AuthPage register />} />
        <Route
          path="cart"
          element={
            <Protected>
              <CartPage />
            </Protected>
          }
        />
        <Route
          path="checkout"
          element={
            <Protected>
              <CheckoutPage />
            </Protected>
          }
        />
        <Route
          path="account"
          element={
            <Protected>
              <AccountPage />
            </Protected>
          }
        />
        <Route
          path="orders"
          element={
            <Protected>
              <OrdersPage />
            </Protected>
          }
        />
        <Route
          path="orders/:id"
          element={
            <Protected>
              <OrderDetailPage />
            </Protected>
          }
        />
        <Route
          path="admin"
          element={
            <Protected admin>
              <AdminLayout />
            </Protected>
          }
        >
          <Route index element={<AdminReportsPage />} />
          <Route path="products" element={<AdminProductsPage />} />
          <Route path="products/:id" element={<AdminProductEditorPage />} />
          <Route path="categories" element={<AdminCategoriesPage />} />
          <Route path="inventory/:id" element={<AdminInventoryPage />} />
          <Route path="orders" element={<OrdersPage admin />} />
          <Route path="orders/:id" element={<OrderDetailPage />} />
        </Route>
        <Route
          path="*"
          element={
            <section className="section">
              <h1>404</h1>
              <Link to="/">TechNest →</Link>
            </section>
          }
        />
      </Route>
    </Routes>
  )
}
