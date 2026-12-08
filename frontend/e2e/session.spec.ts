import { test, expect } from '@playwright/test'
import { createHmac, randomBytes, randomUUID } from 'node:crypto'

test('two tabs recover from expired access JWTs without revoking the shared refresh family', async ({
  page,
  context,
  request,
}) => {
  // Only the isolated check-website.ps1 process supplies this generated key. Never a production fixture.
  const key = process.env.JWT_SECRET_BASE64
  if (!key) throw new Error('Run scripts/check-website.ps1 with its isolated generated JWT key')
  const email = `tabs-${randomUUID()}@example.test`
  const password = randomBytes(24).toString('base64url')
  expect((await request.post('/api/auth/register', { data: { email, password } })).status()).toBe(
    201,
  )
  await page.goto('/login')
  await page.getByLabel('Email', { exact: true }).fill(email)
  await page.getByLabel('Mật khẩu', { exact: true }).fill(password)
  const signedIn = page.waitForResponse((r) => r.url().endsWith('/api/auth/web/login') && r.ok())
  await page.getByRole('button', { name: /Đăng nhập/ }).click()
  const signed = (await (await signedIn).json()) as { accessToken: string }
  await expect(page.getByRole('button', { name: 'Đăng xuất' })).toBeVisible()

  const other = await context.newPage()
  await other.goto('/')
  await expect(other.getByRole('button', { name: 'Đăng xuất' })).toBeVisible()
  expect(await page.evaluate(() => !!navigator.locks)).toBe(true)

  // Signed expired fixture: the real API validates its signature/claims and returns 401; no mocked auth responses.
  const [header, payload] = signed.accessToken.split('.')
  const now = Math.floor(Date.now() / 1000)
  const claims = {
    ...JSON.parse(Buffer.from(payload, 'base64url').toString()),
    iat: now - 600,
    exp: now - 300,
  }
  const input = `${header}.${Buffer.from(JSON.stringify(claims)).toString('base64url')}`
  const expired = `${input}.${createHmac('sha256', Buffer.from(key, 'base64')).update(input).digest('base64url')}`
  const validInput = `${header}.${Buffer.from(JSON.stringify({ ...claims, iat: now, exp: now + 300 })).toString('base64url')}`
  const valid = `${validInput}.${createHmac('sha256', Buffer.from(key, 'base64')).update(validInput).digest('base64url')}`
  expect(
    (await request.get('/api/orders', { headers: { Authorization: `Bearer ${valid}` } })).status(),
  ).toBe(200)
  // Assert actual expiration independently, before coordinating the two browser requests.
  expect(
    (
      await request.get('/api/orders', { headers: { Authorization: `Bearer ${expired}` } })
    ).status(),
  ).toBe(401)

  let arrived = 0
  let release!: () => void
  const bothRequests = new Promise<void>((resolve) => {
    release = resolve
  })
  let concurrentRefresh = 0
  let maximumRefresh = 0
  const refreshStatuses: number[] = []
  const refreshCookies: string[] = []
  const orderStatuses: number[] = []
  for (const tab of [page, other]) {
    let injectExpired = true
    await tab.route('**/api/orders?*', async (route) => {
      if (!injectExpired) return route.continue()
      injectExpired = false
      if (++arrived === 2) release()
      await bothRequests
      await route.continue({
        headers: { ...route.request().headers(), authorization: `Bearer ${expired}` },
      })
    })
    await tab.route('**/api/auth/refresh', async (route) => {
      concurrentRefresh++
      maximumRefresh = Math.max(maximumRefresh, concurrentRefresh)
      const cookies = await context.cookies()
      refreshCookies.push(cookies.find((cookie) => cookie.name === 'REFRESH_TOKEN')?.value ?? '')
      try {
        const result = await route.fetch()
        refreshStatuses.push(result.status())
        await route.fulfill({ response: result })
      } finally {
        concurrentRefresh--
      }
    })
    tab.on('response', (response) => {
      if (new URL(response.url()).pathname === '/api/orders') orderStatuses.push(response.status())
    })
  }
  await Promise.all(
    [page, other].map((tab) =>
      tab.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Đơn hàng' }).click(),
    ),
  )
  await expect.poll(() => orderStatuses.filter((status) => status === 200).length).toBe(2)
  expect(orderStatuses.filter((status) => status === 401)).toHaveLength(2)
  expect(refreshStatuses).toEqual([200, 200])
  expect(maximumRefresh).toBe(1)
  // Never print raw credentials in an assertion/report.
  expect(refreshCookies.every(Boolean) && new Set(refreshCookies).size === 2).toBe(true)
  for (const tab of [page, other]) {
    await expect(tab).toHaveURL(/\/orders/)
    await expect(tab.getByRole('button', { name: 'Đăng xuất' })).toBeVisible()
    expect(
      await tab.evaluate(() => {
        const values = [...Object.values(localStorage), ...Object.values(sessionStorage)]
        return values.every(
          (value) => !value.includes('accessToken') && !value.includes('refreshToken'),
        )
      }),
    ).toBe(true)
  }
  // Concurrent cold session restoration must also use new cookies, after both in-memory JWTs are discarded.
  await Promise.all([page.reload(), other.reload()])
  for (const tab of [page, other]) {
    await expect(tab.getByRole('button', { name: 'Đăng xuất' })).toBeVisible()
    await expect(tab).toHaveURL(/\/orders/)
  }
  expect(refreshStatuses).toEqual([200, 200, 200, 200])
  expect(maximumRefresh).toBe(1)
})
