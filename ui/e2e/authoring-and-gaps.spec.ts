import { expect, test, type APIRequestContext, type Page } from '@playwright/test'
import { UI_BASE_URL, connectThroughUi, readBearerToken } from './fixtures/stack'

async function openAcmeFromGallery(page: Page, specId: string): Promise<void> {
  await page.getByRole('button', { name: 'Acme gallery' }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog).toBeVisible()
  await dialog.getByLabel('Filter Acme examples').fill(specId)
  const item = dialog
    .getByRole('list', { name: 'Acme specifications' })
    .locator('li')
    .filter({ has: page.locator('span.font-mono', { hasText: new RegExp(`^${specId}$`) }) })
    .first()
  await expect(item).toBeVisible()
  await item.getByRole('button', { name: 'Open' }).click()
  await expect(dialog).toBeHidden()
}

async function replaceMonacoContent(page: Page, nextText: string): Promise<void> {
  const editorRoot = page.getByTestId('monaco-spec-editor')
  await expect(editorRoot.locator('.monaco-editor')).toBeVisible({ timeout: 20_000 })
  await editorRoot.locator('.view-lines').click()
  const isMacUa = await page.evaluate(() => /Macintosh|Mac OS X/i.test(navigator.userAgent))
  await page.keyboard.press(isMacUa ? 'Meta+a' : 'Control+a')
  await page.keyboard.press('Backspace')
  await page.keyboard.insertText(nextText)
}

async function stopAllRunningTasks(request: APIRequestContext, token: string): Promise<void> {
  const headers = { Authorization: `Bearer ${token}` }
  const res = await request.get('/tasks', { headers })
  if (!res.ok()) return
  const running = (await res.json()) as Array<{ 'task-id': string }>
  for (const t of running) {
    await request.delete(`/tasks/${t['task-id']}`, { headers })
  }
  if (running.length > 0) {
    await expect
      .poll(
        async () => {
          const check = await request.get('/tasks', { headers })
          const list = (await check.json()) as unknown[]
          return list.length
        },
        { timeout: 15_000 },
      )
      .toBe(0)
  }
}

test.describe('Authoring guards, start refusals, backend gaps (404), XSS safety & SPA reloads', () => {
  test('FR-10: start refusals for 400 diagnostics, 400 bad setting, 409 topic held, and 413 payload > 16 MiB', async ({
    page,
    request,
  }) => {
    const token = readBearerToken()
    await stopAllRunningTasks(request, token)

    await connectThroughUi(page)
    await page.getByRole('link', { name: 'Editor', exact: true }).click()
    await expect(page.getByTestId('monaco-spec-editor').locator('.monaco-editor')).toBeVisible({
      timeout: 20_000,
    })

    // 1. 400 diagnostics from real server when starting an invalid specification
    const taskActions = page.getByLabel('Task actions')
    const brokenSpec = [
      'specification BrokenSpec "Missing uses line" {',
      '  topic "broken-spec"',
      '  source "https://api.example.com"',
      '  get ping "/orders?page=1" {',
      '    store order',
      '  }',
      '}',
    ].join('\n')
    await replaceMonacoContent(page, brokenSpec)
    await page.getByRole('button', { name: 'Start task' }).click()
    await expect(taskActions.getByRole('alert')).toContainText(
      'The specification has errors that must be fixed before starting a task.',
    )
    await expect(page.getByRole('button', { name: /Jump to problems/ })).toBeVisible()
    await expect(page.getByLabel('Problems').getByText('spec.missing-uses')).toBeVisible()

    // 2a. Client-blocked limit=0 (never calls PUT /tasks)
    await openAcmeFromGallery(page, 'acme-orders')
    let putCount = 0
    page.on('request', (req) => {
      if (req.method() === 'PUT' && req.url().includes('/tasks')) {
        putCount++
      }
    })
    await page.getByLabel('Limit (entries, 1 or more)').fill('0')
    await page.getByRole('button', { name: 'Start task' }).click()
    await expect(taskActions.getByRole('alert')).toContainText('Limit must be a whole number of 1 or more.')
    expect(putCount).toBe(0)

    // 2b. Server 400 bad setting response highlights the named field and displays server message
    await page.getByLabel('Limit (entries, 1 or more)').fill('5')
    await page.route('**/tasks*', async (route) => {
      if (route.request().method() === 'PUT') {
        await route.fulfill({
          status: 400,
          contentType: 'application/json',
          body: JSON.stringify({ message: 'Invalid setting limit: must be positive' }),
        })
        return
      }
      await route.continue()
    })
    await page.getByRole('button', { name: 'Start task' }).click()
    await expect(taskActions.getByRole('alert')).toContainText('Invalid setting limit: must be positive')
    await expect(page.getByLabel('Limit (entries, 1 or more)')).toHaveAttribute('aria-invalid', 'true')
    await page.unroute('**/tasks*')

    // 3. 413 payload > 16 MiB refusal (server returns 413 and UI does not resend)
    await page.getByLabel('Limit (entries, 1 or more)').fill('')
    let attempts413 = 0
    await page.route('**/tasks*', async (route) => {
      if (route.request().method() === 'PUT') {
        attempts413++
        await route.fulfill({
          status: 413,
          contentType: 'application/json',
          body: JSON.stringify({ message: 'Request body exceeds 16 MiB' }),
        })
        return
      }
      await route.continue()
    })
    await page.getByRole('button', { name: 'Start task' }).click()
    await expect(taskActions.getByRole('alert')).toContainText(
      'The specification is larger than the 16 MiB limit the server reads.',
    )
    expect(attempts413).toBe(1)
    await page.unroute('**/tasks*')

    // 4. Real 409 topic held while acme-slow runs
    await openAcmeFromGallery(page, 'acme-slow')
    await page.getByRole('button', { name: 'Start task' }).click()
    await expect(page.getByRole('link', { name: 'Open task detail' })).toBeVisible({ timeout: 15_000 })

    // Starting acme-slow a second time while first holds topic acme-orders-from -> real 409
    await page.getByRole('button', { name: 'Start task' }).click()
    await expect(taskActions.getByRole('alert')).toContainText('A running task already holds this topic.')
    await expect(page.getByRole('link', { name: 'Open running tasks' })).toBeVisible()

    // Clean up running acme-slow task
    await stopAllRunningTasks(request, token)
  })

  test('FR-12, FR-26 & FR-47: dry-run journey refusal, recrawl previous field toggle, and HTML-as-text XSS safety', async ({
    page,
  }) => {
    await connectThroughUi(page)
    await page.getByRole('link', { name: 'Editor', exact: true }).click()
    await expect(page.getByTestId('monaco-spec-editor').locator('.monaco-editor')).toBeVisible({
      timeout: 20_000,
    })

    // FR-23: Format button is absent until backend exposes POST /specifications/format
    await expect(page.getByRole('button', { name: 'Format', exact: true })).toHaveCount(0)

    // FR-26: Recrawl `previous` field hidden for acme-orders, visible for acme-site-recrawl
    await openAcmeFromGallery(page, 'acme-orders')
    await expect(page.getByLabel('Compare with earlier crawl (previous topic)')).toHaveCount(0)

    await openAcmeFromGallery(page, 'acme-site-recrawl')
    await expect(page.getByLabel('Compare with earlier crawl (previous topic)')).toBeVisible()

    // FR-12: Dry-run refusal guard on acme-export-journey disables Run dry run with exact message
    await openAcmeFromGallery(page, 'acme-export-journey')
    await page.getByRole('tab', { name: 'Dry run' }).click()
    await page.getByLabel('Function to try').selectOption('export')
    await expect(page.getByText('A journey cannot be tried')).toBeVisible()
    await expect(page.getByRole('button', { name: 'Run dry run' })).toBeDisabled()

    // FR-47: HTML-as-text XSS safety in dry-run stored output
    await openAcmeFromGallery(page, 'acme-orders')
    await page.getByRole('tab', { name: 'Dry run' }).click()
    const xssPayload = JSON.stringify({
      orders: [
        {
          id: 'A-XSS-1',
          status: '<script>window.__dcXss=true</script><img src=x onerror="window.__dcXss=true">',
          customer: 'C-101',
        },
      ],
      nextPage: null,
    })
    await page.getByLabel('Response body').fill(xssPayload)
    await page.getByRole('button', { name: 'Run dry run' }).click()

    const resultRegion = page.getByLabel('Dry run result')
    await expect(resultRegion).toBeVisible({ timeout: 15_000 })
    await expect(resultRegion.getByText('A-XSS-1', { exact: true })).toBeVisible()
    await expect(resultRegion.locator('pre').filter({ hasText: '<script>window.__dcXss=true</script>' })).toBeVisible()

    const xssExecuted = await page.evaluate(() => (window as unknown as { __dcXss?: unknown }).__dcXss)
    expect(xssExecuted).toBeUndefined()
  })

  test('FR-20, FR-24 & FR-38: backend-gap 404 states for Draft, Topic content, and Language missing version fallback', async ({
    page,
  }) => {
    const pageErrors: string[] = []
    page.on('pageerror', (err) => pageErrors.push(String(err)))

    await connectThroughUi(page)

    // 1. Draft endpoint returning 404 -> clean absent state, nothing faked
    await page.route('**/specifications/draft', async (route) => {
      await route.fulfill({
        status: 404,
        contentType: 'application/json',
        body: JSON.stringify({ message: 'Not found' }),
      })
    })
    await page.getByRole('link', { name: 'Draft', exact: true }).click()
    await expect(page.getByRole('heading', { name: 'Draft specification' })).toBeVisible()
    await page.getByRole('button', { name: 'acme-openapi.yaml' }).click()
    await expect(page.getByText('Drafting is not available on this server')).toBeVisible()
    await expect(page.getByText('Nothing was faked.')).toBeVisible()
    await expect(page.getByText('just draft examples/compose/acme/acme-openapi.yaml')).toBeVisible()
    await page.unroute('**/specifications/draft')

    // 2. Topic content endpoint returning 404 -> clean absent state, nothing faked
    await page.route('**/topics/**', async (route) => {
      await route.fulfill({
        status: 404,
        contentType: 'application/json',
        body: JSON.stringify({ message: 'Not found' }),
      })
    })
    await page.getByRole('link', { name: 'Topics', exact: true }).click()
    await page.getByRole('tab', { name: 'Topic content' }).click()
    await page.getByLabel('Topic name').fill('acme-orders')
    await page.getByRole('button', { name: 'Browse topic' }).click()
    await expect(page.getByText('Topic browsing is not yet exposed by this server')).toBeVisible()
    await expect(page.getByText('This server returned 404 when reading "acme-orders"')).toBeVisible()
    await expect(page.getByRole('link', { name: 'Open dry run in Editor' })).toBeVisible()
    await page.unroute('**/topics/**')

    // 3. Language reference 404 missing version fallback (real server 404 for api/99)
    await page.goto('/ui/language?feature=api&version=99')
    // Since session was in-memory only, re-authenticate cleanly when redirected after full page.goto
    if (page.url().includes('/ui/connect')) {
      await page.getByLabel('Bearer token').fill(readBearerToken())
      await page.getByRole('button', { name: 'Connect' }).click()
    }
    await expect(page.getByRole('heading', { name: 'Language reference' })).toBeVisible()
    await expect(page.getByText('Feature api 99 was not found')).toBeVisible({ timeout: 10_000 })
    await expect(page.getByRole('heading', { name: 'Available features on this server' })).toBeVisible()
    await expect(page.getByRole('button', { name: /api 1/ }).first()).toBeVisible()

    expect(pageErrors).toEqual([])
  })

  test('FR-47 & FR-50: reloading every /ui/* route loads in < 1 s with zero console errors and zero external requests', async ({
    page,
  }) => {
    const expectedOrigin = new URL(UI_BASE_URL).origin
    const externalRequests: string[] = []
    const consoleErrors: string[] = []
    const pageErrors: string[] = []

    page.on('request', (req) => {
      const url = new URL(req.url())
      if (url.origin !== expectedOrigin) {
        externalRequests.push(req.url())
      }
    })
    page.on('console', (msg) => {
      if (msg.type() === 'error') {
        consoleErrors.push(msg.text())
      }
    })
    page.on('pageerror', (err) => {
      pageErrors.push(String(err))
    })

    // Opt into per-tab sessionStorage so full reloads stay on each authenticated route
    await connectThroughUi(page, { rememberInTab: true })

    const routes: Array<{ path: string; heading: string }> = [
      { path: '/ui/', heading: 'Overview' },
      { path: '/ui/tasks', heading: 'Tasks' },
      { path: '/ui/editor', heading: 'Specification editor' },
      { path: '/ui/draft', heading: 'Draft specification' },
      { path: '/ui/language', heading: 'Language reference' },
      { path: '/ui/hosts', heading: 'Hosts' },
      { path: '/ui/metrics', heading: 'Metrics' },
      { path: '/ui/topics', heading: 'Topics' },
      { path: '/ui/server', heading: 'Server' },
      { path: '/ui/demo', heading: 'Acme guided demo' },
    ]

    for (const route of routes) {
      const started = performance.now()
      await page.goto(route.path, { waitUntil: 'domcontentloaded' })
      await expect(page.getByRole('heading', { name: route.heading, level: 1 })).toBeVisible({
        timeout: 10_000,
      })
      const loadElapsedMs = performance.now() - started
      expect(
        loadElapsedMs,
        `Initial navigation to ${route.path} took ${Math.round(loadElapsedMs)}ms (budget < 1000ms)`,
      ).toBeLessThan(1_000)

      const reloadStarted = performance.now()
      await page.reload({ waitUntil: 'domcontentloaded' })
      await expect(page.getByRole('heading', { name: route.heading, level: 1 })).toBeVisible({
        timeout: 10_000,
      })
      const reloadElapsedMs = performance.now() - reloadStarted
      expect(
        reloadElapsedMs,
        `Reload of ${route.path} took ${Math.round(reloadElapsedMs)}ms (budget < 1000ms)`,
      ).toBeLessThan(1_000)
    }

    expect(consoleErrors).toEqual([])
    expect(pageErrors).toEqual([])
    expect(externalRequests).toEqual([])
  })
})
