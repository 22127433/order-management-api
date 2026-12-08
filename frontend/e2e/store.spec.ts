import { test, expect } from '@playwright/test'
import { randomBytes, randomUUID } from 'node:crypto'
import { readFileSync } from 'node:fs'

test('customer checkout, durable retry, admin fulfillment and ownership', async ({
  page,
  request,
}) => {
  const email = process.env.E2E_ADMIN_EMAIL
  const password = process.env.E2E_ADMIN_PASSWORD
  if (!email || !password)
    throw new Error('Set E2E_ADMIN_EMAIL and E2E_ADMIN_PASSWORD for an isolated demo database')
  expect((await request.get('/api/shop-config')).status()).toBe(200)
  const adminResponse = await request.post('/api/auth/login', { data: { email, password } })
  expect(adminResponse.status()).toBe(200)
  const admin = (await adminResponse.json()) as { accessToken: string }
  const headers = { Authorization: `Bearer ${admin.accessToken}` }
  const name = `Keyboard ${randomUUID().slice(0, 8)}`
  const p = await request.post('/api/products', {
    headers,
    data: { name, description: 'A compact mechanical keyboard', price: 500000, stockQuantity: 3 },
  })
  expect(p.status()).toBe(201)
  const product = (await p.json()) as { id: number }
  const detail = (await (
    await request.get(`/api/admin/catalog/products/${product.id}`, { headers })
  ).json()) as { variants: { id: number }[] }
  const variantId = detail.variants[0].id
  const o = await request.post(`/api/admin/catalog/products/${product.id}/options`, {
    headers,
    data: { code: 'color', nameVi: 'Màu', nameEn: 'Color' },
  })
  expect(o.status()).toBe(201)
  const optionId = (await o.json()) as number
  const v = await request.post(
    `/api/admin/catalog/products/${product.id}/options/${optionId}/values`,
    { headers, data: { code: 'white', labelVi: 'Trắng', labelEn: 'White' } },
  )
  const valueId = (await v.json()) as number
  expect(
    (
      await request.put(`/api/admin/catalog/products/${product.id}/variants/${variantId}`, {
        headers,
        data: { sku: `KB-${product.id}`, price: 500000, active: true, valueIds: [valueId] },
      })
    ).status(),
  ).toBe(200)
  const uploaded = await request.post(`/api/admin/catalog/products/${product.id}/images`, {
    headers,
    multipart: {
      file: {
        name: 'fixture.png',
        mimeType: 'image/png',
        buffer: readFileSync(new URL('./fixtures/pixel.png', import.meta.url)),
      },
    },
  })
  expect(uploaded.status()).toBe(201)
  const image = (await uploaded.json()) as { id: number }
  const customerEmail = `customer-${randomUUID()}@example.test`
  const customerPassword = randomBytes(24).toString('base64url')
  await page.goto('/register')
  await page.getByLabel('Email', { exact: true }).fill(customerEmail)
  await page.getByLabel('Mật khẩu', { exact: true }).fill(customerPassword)
  const loggedIn = page.waitForResponse(
    (r) => r.url().endsWith('/api/auth/web/login') && r.status() === 200,
  )
  await page.getByRole('button', { name: /Tạo tài khoản/ }).click()
  const customer = (await (await loggedIn).json()) as { accessToken: string }
  for (const keyed of [false, true]) {
    const bypass = await request.post('/api/orders', {
      headers: {
        Authorization: `Bearer ${customer.accessToken}`,
        ...(keyed ? { 'Idempotency-Key': randomUUID() } : {}),
      },
      data: { items: [{ variantId, quantity: 1 }] },
    })
    expect(bypass.status()).toBe(403)
  }
  await page
    .getByRole('navigation', { name: 'Main' })
    .getByRole('link', { name: 'Tài khoản' })
    .click()
  await page.getByRole('button', { name: 'Thêm địa chỉ' }).click()
  for (const [label, value] of Object.entries({
    'Họ tên người nhận': 'Demo Customer',
    'Số điện thoại': '0900000000',
    'Tỉnh / thành phố': 'Hồ Chí Minh',
    'Quận / huyện': 'Quận 1',
    'Phường / xã': 'Bến Nghé',
    'Số nhà, tên đường': '1 Demo Street',
  }))
    await page.getByLabel(label, { exact: true }).last().fill(value)
  await page.getByRole('button', { name: 'Lưu thay đổi' }).last().click()
  await expect(page.getByText('1 Demo Street', { exact: false })).toBeVisible()
  await page.goto('/')
  await page.locator('input[name="keyword"]').fill(name)
  await page.locator('form.filters button[type="submit"]').click()
  await expect(page.locator('.product-card')).toHaveCount(1)
  await page.locator('.product-card').click()
  await page.getByRole('button', { name: 'Trắng' }).click()
  await page.getByRole('button', { name: /Thêm vào giỏ/ }).click()
  await expect(page.getByRole('status')).toContainText('Đã thêm')
  await page.goto('/cart')
  await page.getByRole('link', { name: /Tiến hành đặt hàng/ }).click()
  const placed = page.waitForResponse(
    (r) => r.url().endsWith('/api/checkout') && r.request().method() === 'POST',
  )
  await page.getByRole('button', { name: /Đặt hàng COD/ }).click()
  const response = await placed
  expect(response.status()).toBe(201)
  const result = (await response.json()) as { order: { id: number }; payableAmount: string }
  expect(result.payableAmount).toBe('530000.00')
  await expect(page.getByText('Đặt hàng thành công', { exact: true })).toBeVisible()
  const replay = await request.post('/api/checkout', {
    headers: {
      Authorization: `Bearer ${customer.accessToken}`,
      'Idempotency-Key': response.request().headers()['idempotency-key'],
    },
    data: response.request().postDataJSON(),
  })
  expect(replay.status()).toBe(200)
  expect(replay.headers()['idempotency-replayed']).toBe('true')
  expect((await replay.json()).order.id).toBe(result.order.id)
  expect(
    (
      await request.get('/api/admin/categories', {
        headers: { Authorization: `Bearer ${customer.accessToken}` },
      })
    ).status(),
  ).toBe(403)
  expect((await request.get(`/api/orders/${result.order.id}/fulfillment`)).status()).toBe(401)
  await page.reload()
  await expect(
    page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Tài khoản' }),
  ).toBeVisible()
  // A separate CREATED order can be cancelled by its owner and restores its unit once.
  await page.goto(`/products/${product.id}`)
  await page.getByRole('button', { name: 'Trắng' }).click()
  await page.getByRole('button', { name: /Thêm vào giỏ/ }).click()
  await expect(page.getByRole('status')).toContainText('Đã thêm')
  await page.goto('/cart')
  await page.getByRole('link', { name: /Tiến hành đặt hàng/ }).click()
  const secondCheckout = page.waitForResponse(
    (r) => r.url().endsWith('/api/checkout') && r.request().method() === 'POST',
  )
  await page.getByRole('button', { name: /Đặt hàng COD/ }).click()
  const second = await secondCheckout
  expect(second.status()).toBe(201)
  const cancelledId = (await second.json()).order.id as number
  const cancelled = page.waitForResponse((r) => r.url().endsWith(`/orders/${cancelledId}/cancel`))
  page.once('dialog', (dialog) => dialog.accept())
  await page.getByRole('button', { name: 'Hủy đơn hàng', exact: true }).click()
  expect((await cancelled).status()).toBe(200)
  await expect(page.getByRole('button', { name: 'Hủy đơn hàng', exact: true })).toHaveCount(0)
  await expect(page.getByText('Đơn hàng đang chờ cửa hàng xác nhận.', { exact: true })).toHaveCount(
    0,
  )
  const cancelledDetail = await request.get(`/api/orders/${cancelledId}/fulfillment`, {
    headers: { Authorization: `Bearer ${customer.accessToken}` },
  })
  expect((await cancelledDetail.json()).codStatus).toBe('VOIDED')
  await page.goto('/orders')
  await page.locator('select[name="status"]').selectOption('CANCELLED')
  await page.locator('form.filters button[type="submit"]').click()
  await expect(page.locator('tbody tr').filter({ hasText: `#${cancelledId}` })).toBeVisible()
  await page.getByRole('button', { name: 'Đăng xuất', exact: true }).click()
  await expect(page.getByRole('link', { name: 'Đăng nhập', exact: true })).toBeVisible()
  await page.goto('/login')
  await page.getByLabel('Email', { exact: true }).fill(email)
  await page.getByLabel('Mật khẩu', { exact: true }).fill(password)
  await page.getByRole('button', { name: /Đăng nhập/ }).click()
  await expect(
    page
      .getByRole('navigation', { name: 'Main' })
      .getByRole('link', { name: 'Quản trị', exact: true }),
  ).toBeVisible()
  await page.goto(`/admin/orders/${result.order.id}`)
  await page.getByRole('button', { name: 'Xác nhận', exact: true }).click()
  await expect(page.getByRole('button', { name: 'Bàn giao vận chuyển', exact: true })).toBeVisible()
  await page.getByRole('button', { name: 'Bàn giao vận chuyển', exact: true }).click()
  await page.getByRole('button', { name: 'Đánh dấu đã giao', exact: true }).click()
  await expect(page.getByText('Chưa thu COD', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: 'Ghi nhận thu COD', exact: true }).click()
  await expect(page.getByText('Đã thu COD', { exact: true })).toBeVisible()
  await page.goto(`/admin/inventory/${variantId}`)
  await expect(page.getByText('CONSISTENT', { exact: true })).toBeVisible()
  await page.getByLabel('Số lượng tăng / giảm', { exact: true }).fill('-1')
  await page.getByLabel('Lý do', { exact: true }).fill('Demo damaged item')
  const adjusted = page.waitForResponse(
    (r) =>
      r.url().endsWith(`/api/admin/variants/${variantId}/adjust-stock`) &&
      r.request().method() === 'POST',
  )
  await page.getByRole('button', { name: 'Lưu thay đổi', exact: true }).click()
  const adjustment = await adjusted
  expect(adjustment.status()).toBe(200)
  const retryStock = await request.post(`/api/admin/variants/${variantId}/adjust-stock`, {
    headers: { ...headers, 'Idempotency-Key': adjustment.request().headers()['idempotency-key'] },
    data: adjustment.request().postDataJSON(),
  })
  expect(retryStock.status()).toBe(200)
  expect(retryStock.headers()['idempotency-replayed']).toBe('true')
  expect((await retryStock.json()).stockQuantity).toBe(1)
  await page.goto(`/admin/products/${product.id}`)
  await page.getByRole('button', { name: 'Ngừng bán', exact: true }).click()
  await expect(page.getByRole('button', { name: 'Bật bán', exact: true })).toBeVisible()
  expect((await request.get(`/api/catalog/products/${product.id}`)).status()).toBe(404)
  expect((await request.get(`/api/catalog/images/${image.id}`)).status()).toBe(404)
  await page.reload()
  await expect(page.locator('.admin-images img')).toHaveAttribute('src', /^blob:/)
  await page.getByRole('button', { name: 'Bật bán', exact: true }).click()
  await expect(page.getByRole('button', { name: 'Ngừng bán', exact: true })).toBeVisible()
  expect((await request.get(`/api/catalog/images/${image.id}`)).status()).toBe(200)
})

test('mobile catalog and language switch remain usable', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Thiết kế cho mỗi ngày' })).toBeVisible()
  await page.getByRole('button', { name: 'Change language' }).click()
  await expect(page.getByRole('heading', { name: 'Made for your everyday' })).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
})
