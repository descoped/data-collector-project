import AxeBuilder from '@axe-core/playwright'
import { expect, test } from '@playwright/test'
import { DC_DIRECT_URL, UI_BASE_URL, connectThroughUi, readBearerToken } from './fixtures/stack'

test.describe('M0 Connect, Overview, Proxy, CSP & Accessibility', () => {
  test('proxy serves /ui/, redirects /, sets strict CSP without unsafe-inline scripts, and proxies API paths (FR-47, FR-50)', async ({
    request,
  }) => {
    const rootRes = await request.get('/', { maxRedirects: 0 })
    expect(rootRes.status()).toBe(302)
    expect(rootRes.headers()['location']).toMatch(/\/ui\/$/)

    const uiRes = await request.get('/ui/connect')
    expect(uiRes.status()).toBe(200)
    const csp = uiRes.headers()['content-security-policy'] ?? ''
    expect(csp).toContain("default-src 'self'")
    expect(csp).toContain("script-src 'self'")
    expect(csp).not.toMatch(/script-src[^;]*'unsafe-inline'/)
    expect(csp).not.toContain('unsafe-eval')
    expect(uiRes.headers()['access-control-allow-origin']).toBeUndefined()

    // Reloading any SPA sub-route serves index.html cleanly
    const subRouteRes = await request.get('/ui/tasks')
    expect(subRouteRes.status()).toBe(200)
    expect(await subRouteRes.text()).toContain('<div id="root"></div>')

    // API paths reach dc through the proxy (401 without token, 200 with token)
    const unauthPing = await request.get('/ping')
    expect(unauthPing.status()).toBe(401)

    const token = readBearerToken()
    const authPing = await request.get('/ping', {
      headers: { Authorization: `Bearer ${token}` },
    })
    expect(authPing.status()).toBe(200)
    expect(authPing.headers()['access-control-allow-origin']).toBeUndefined()

    const authHealth = await request.get('/health', {
      headers: { Authorization: `Bearer ${token}` },
    })
    expect(authHealth.status()).toBe(200)
    const healthJson = (await authHealth.json()) as { status: string }
    expect(healthJson.status).toBe('UP')
  })

  test('FR-01 & FR-46: origin validation, CORS refusal, wrong token refusal, and valid connect to Overview (FR-02)', async ({
    page,
  }) => {
    const externalRequests: string[] = []
    const authOrigins = new Set<string>()
    const consoleMessages: string[] = []
    const expectedOrigin = new URL(UI_BASE_URL).origin

    page.on('request', (req) => {
      const url = new URL(req.url())
      if (url.origin !== expectedOrigin && url.origin !== new URL(DC_DIRECT_URL).origin) {
        externalRequests.push(req.url())
      }
      if (req.headers()['authorization']) {
        authOrigins.add(url.origin)
      }
    })
    page.on('console', (msg) => {
      consoleMessages.push(msg.text())
    })

    await page.goto('/ui/connect')
    await expect(page.getByRole('heading', { name: 'Connect to dc' })).toBeVisible()

    // Address field is pre-filled with page origin
    const originInput = page.getByLabel('Server address')
    await expect(originInput).toHaveValue(expectedOrigin)

    // Non-loopback http:// refused before sending anything
    await originInput.fill('http://dc.example.com:9990')
    await page.getByLabel('Bearer token').fill('not-sent')
    await page.getByRole('button', { name: 'Connect' }).click()
    await expect(page.getByRole('alert')).toContainText('Plain http:// is refused')
    expect(authOrigins.size).toBe(0)

    // Cross-origin with CORS off shows plain message
    await originInput.fill(DC_DIRECT_URL)
    await page.getByLabel('Bearer token').fill('cross-origin-test')
    await page.getByRole('button', { name: 'Connect' }).click()
    await expect(page.getByRole('alert')).toContainText('This server does not allow the UI to call it from here.')

    // Wrong token on same origin returns 401, clears input, shows refusal
    await originInput.fill(expectedOrigin)
    const tokenInput = page.getByLabel('Bearer token')
    await tokenInput.fill('definitely-wrong-token')
    await page.getByRole('button', { name: 'Connect' }).click()
    await expect(page.getByRole('alert')).toContainText('The token was refused')
    await expect(tokenInput).toHaveValue('')

    // Valid token connects and opens Overview with UP, Alive, Ready lamps
    const token = readBearerToken()
    await tokenInput.fill(token)
    await page.getByRole('button', { name: 'Connect' }).click()

    await expect(page.getByRole('heading', { name: 'Overview' })).toBeVisible()
    await expect(page.getByText('Server UP')).toBeVisible()
    await expect(page.getByText('Alive', { exact: true }).first()).toBeVisible()
    await expect(page.getByText('Ready', { exact: true }).first()).toBeVisible()

    // Zero external origin requests (FR-47)
    expect(externalRequests).toEqual([])

    // Token never leaks into localStorage, sessionStorage (unchecked), cookies, URL, or console (FR-46)
    const storageCheck = await page.evaluate(() => ({
      localStorageLen: window.localStorage.length,
      sessionStorageLen: window.sessionStorage.length,
      cookie: document.cookie,
      href: window.location.href,
    }))
    expect(storageCheck.localStorageLen).toBe(0)
    expect(storageCheck.sessionStorageLen).toBe(0)
    expect(storageCheck.cookie).toBe('')
    expect(storageCheck.href).not.toContain(token)
    expect(consoleMessages.join('\n')).not.toContain(token)

    // Reloading /ui/connect works cleanly
    await page.reload()
    await expect(page.getByRole('heading', { name: 'Connect to dc' })).toBeVisible()
  })

  test('FR-41 & FR-42: axe WCAG 2.2 AA has zero violations on Connect and Overview in light and dark themes', async ({
    page,
  }) => {
    const checkAxe = async () => {
      const results = await new AxeBuilder({ page })
        .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'])
        .analyze()
      expect(results.violations).toEqual([])
    }

    // Connect screen — light
    await page.emulateMedia({ colorScheme: 'light' })
    await page.goto('/ui/connect')
    await expect(page.getByRole('heading', { name: 'Connect to dc' })).toBeVisible()
    await checkAxe()

    // Connect screen — dark
    await page.getByRole('button', { name: /switch to dark theme/i }).click()
    await expect(page.locator('html')).toHaveClass(/dark/)
    await checkAxe()

    // Overview screen — dark
    await connectThroughUi(page)
    await expect(page.getByText('Server UP')).toBeVisible()
    await checkAxe()

    // Overview screen — light
    await page.getByRole('button', { name: /switch to light theme/i }).click()
    await expect(page.locator('html')).not.toHaveClass(/dark/)
    await checkAxe()
  })

  test('FR-43: 390px phone viewport has zero horizontal overflow on Connect and Overview', async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 })
    await page.goto('/ui/connect')
    await expect(page.getByRole('heading', { name: 'Connect to dc' })).toBeVisible()

    const connectOverflow = await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)
    expect(connectOverflow).toBe(true)

    await connectThroughUi(page)
    await expect(page.getByText('Server UP')).toBeVisible()

    const overviewOverflow = await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)
    expect(overviewOverflow).toBe(true)

    // Mobile drawer opens cleanly
    await page.getByRole('button', { name: 'Open navigation menu' }).click()
    await expect(page.getByRole('link', { name: 'Tasks' })).toBeVisible()
  })
})
