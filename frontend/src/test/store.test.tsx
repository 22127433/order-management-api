import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import '../i18n'
import i18n from '../i18n'
import { ProductCard, money } from '../ui'
import { ProductDetail } from '../pages/Store'
import { AuthPage } from '../pages/Customer'
import { api } from '../api'

const login = vi.fn()
vi.mock('../auth', () => ({useAuth:() => ({user:{id:1,email:'demo@example.test',role:'CUSTOMER'},login})}))
vi.mock('../api', async original => ({...await original<typeof import('../api')>(),api:vi.fn()}))
const card = {id:1,name:'Bàn phím',description:'Compact keyboard',categoryId:null,minPrice:100000,maxPrice:200000,stockQuantity:2,imageUrl:null,active:true,metadataRevision:0}
function wrap(node: React.ReactNode, route = '/') {
  const client = new QueryClient({defaultOptions:{queries:{retry:false},mutations:{retry:false}}})
  return render(<QueryClientProvider client={client}><MemoryRouter initialEntries={[route]}>{node}</MemoryRouter></QueryClientProvider>)
}
beforeEach(async () => {vi.clearAllMocks();await i18n.changeLanguage('vi')})
describe('storefront', () => {
  it('formats whole VND and renders a product without an uploaded image', () => {
    wrap(<ProductCard product={card}/>);
    expect(screen.getByRole('link')).toHaveAttribute('href','/products/1');expect(screen.getByText('Bàn phím')).toBeVisible();expect(money(100000)).toContain('100.000')
  })
  it('requires a complete SKU selection and submits variantId rather than client prices', async () => {
    vi.mocked(api).mockResolvedValueOnce({product:card,variants:[{id:4,productId:1,sku:'KB-WHITE',price:100000,stockQuantity:2,active:true,currency:'VND',valueIds:[7]}],options:[{id:5,code:'color',name:'Màu',values:[{id:7,code:'white',label:'Trắng'}]}],images:[]}).mockResolvedValue({})
    wrap(<Routes><Route path="/products/:id" element={<ProductDetail/>}/></Routes>,'/products/1')
    expect(await screen.findByRole('button',{name:/Thêm vào giỏ/})).toBeDisabled()
    await userEvent.click(screen.getByRole('button',{name:'Trắng'}));await userEvent.click(screen.getByRole('button',{name:/Thêm vào giỏ/}))
    await waitFor(() => expect(api).toHaveBeenCalledWith('/api/cart/items',expect.objectContaining({method:'POST',body:JSON.stringify({variantId:4,quantity:1})})))
    expect(await screen.findByRole('status')).toHaveTextContent('Đã thêm')
  })
  it('renders English content after changing locale', async () => {
    await i18n.changeLanguage('en');wrap(<ProductCard product={card}/>);expect(screen.getByText(/From/)).toBeVisible()
  })
  it('signs in through the browser auth flow', async () => {
    login.mockResolvedValue(undefined);wrap(<AuthPage/>,'/login')
    await userEvent.type(screen.getByLabelText('Email'),'customer@example.test');await userEvent.type(screen.getByLabelText('Mật khẩu'),'temporary-demo-password')
    await userEvent.click(screen.getByRole('button',{name:/Đăng nhập/}));await waitFor(() => expect(login).toHaveBeenCalledWith('customer@example.test','temporary-demo-password'))
  })
})
