import { expect, test } from '@playwright/test'
import {
  DC_DIRECT_URL,
  HOME_HEADING,
  UI_BASE_URL,
  authHeaders,
  connectThroughUi,
  expectNoAxeViolations,
  expectNoSidewaysScroll,
  readBearerToken,
} from './fixtures/stack'

test.describe('Connect, proxy and security headers', () => {
  test('the proxy serves /ui/, redirects /, sets a strict CSP and passes the API paths to dc', async ({ request }) => {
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

    // reloading a route of the app is answered with the app
    const subRouteRes = await request.get('/ui/tasks')
    expect(subRouteRes.status()).toBe(200)
    expect(await subRouteRes.text()).toContain('<div id="root"></div>')

    expect((await request.get('/ping')).status()).toBe(401)
    for (const path of ['/ping', '/tasks', '/specifications', '/topics', '/limits', '/health']) {
      const res = await request.get(path, { headers: authHeaders() })
      expect(res.status(), path).toBe(200)
      expect(res.headers()['content-type'] ?? '', path).not.toContain('text/html')
      expect(res.headers()['access-control-allow-origin'], path).toBeUndefined()
    }
  })

  test('the address is checked, another origin and a wrong token are refused, and the token opens Author', async ({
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
    page.on('console', (msg) => consoleMessages.push(msg.text()))

    await page.goto('/ui/connect')
    await expect(page.getByRole('heading', { name: 'Connect to dc' })).toBeVisible()

    const originInput = page.getByLabel('Server address')
    await expect(originInput).toHaveValue(expectedOrigin)

    // plain http outside this machine is refused before anything is sent
    await originInput.fill('http://dc.example.com:9990')
    await page.getByLabel('Bearer token').fill('not-sent')
    await page.getByRole('button', { name: 'Connect' }).click()
    await expect(page.getByRole('alert')).toContainText('Plain http:// is refused')
    expect(authOrigins.size).toBe(0)

    // another origin, with CORS off
    await originInput.fill(DC_DIRECT_URL)
    await page.getByLabel('Bearer token').fill('cross-origin-test')
    await page.getByRole('button', { name: 'Connect' }).click()
    await expect(page.getByRole('alert')).toContainText('This server does not allow the UI to call it from here.')

    await originInput.fill(expectedOrigin)
    const tokenInput = page.getByLabel('Bearer token')
    await tokenInput.fill('definitely-wrong-token')
    await page.getByRole('button', { name: 'Connect' }).click()
    await expect(page.getByRole('alert')).toContainText('The token was refused')
    await expect(tokenInput).toHaveValue('')

    const token = readBearerToken()
    await tokenInput.fill(token)
    await page.getByRole('button', { name: 'Connect' }).click()
    await expect(page.getByRole('heading', { name: HOME_HEADING })).toBeVisible()
    await expect(page.getByRole('status').filter({ hasText: 'Server up' })).toBeVisible()

    expect(externalRequests).toEqual([])

    // without "Remember token for this tab" the token is in memory alone
    const kept = await page.evaluate(() => ({
      local: window.localStorage.length,
      session: window.sessionStorage.length,
      cookie: document.cookie,
      href: window.location.href,
    }))
    expect(kept).toMatchObject({ local: 0, session: 0, cookie: '' })
    expect(kept.href).not.toContain(token)
    expect(consoleMessages.join('\n')).not.toContain(token)

    // so a reload asks for it again
    await page.reload()
    await expect(page.getByRole('heading', { name: 'Connect to dc' })).toBeVisible()
  })

  test('Connect and Author have no axe WCAG 2.2 AA violations in the light and the dark theme', async ({ page }) => {
    await page.emulateMedia({ colorScheme: 'light' })
    await page.goto('/ui/connect')
    await expect(page.getByRole('heading', { name: 'Connect to dc' })).toBeVisible()
    await expectNoAxeViolations(page, 'Connect (light)')

    await page.getByRole('button', { name: 'Switch to dark theme' }).click()
    await expect(page.locator('html')).toHaveClass(/dark/)
    await expectNoAxeViolations(page, 'Connect (dark)')

    await connectThroughUi(page)
    await expect(page.getByRole('status').filter({ hasText: 'Server up' })).toBeVisible()
    await expect(page.locator('html')).toHaveClass(/dark/)
    await expectNoAxeViolations(page, 'Author home (dark)')

    await page.getByRole('button', { name: 'Light theme' }).click()
    await expect(page.locator('html')).not.toHaveClass(/dark/)
    await expectNoAxeViolations(page, 'Author home (light)')
  })

  test('at 390px Connect and Author do not scroll sideways, and the menu opens the navigation', async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 })
    await page.goto('/ui/connect')
    await expect(page.getByRole('heading', { name: 'Connect to dc' })).toBeVisible()
    await expectNoSidewaysScroll(page, 'Connect')

    await connectThroughUi(page)
    await expect(page.getByRole('heading', { name: 'Worked examples' })).toBeVisible()
    await expectNoSidewaysScroll(page, 'Author home')

    await page.getByRole('button', { name: 'Open navigation menu' }).click()
    await expect(page.getByRole('dialog').getByRole('link', { name: 'Tasks', exact: true })).toBeVisible()
  })
})
