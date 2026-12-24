import { expect, test, type Page } from '@playwright/test'
import {
  STORAGE_WAIT_MS,
  UI_BASE_URL,
  acmeCopy,
  connectThroughUi,
  deleteStored,
  evidenceTab,
  navigate,
  openExample,
  openFile,
  seedRun,
  stopTasksOf,
  workerOf,
} from './fixtures/stack'

const HOSTILE =
  '<script>window.__dcXss=true</script><img src="x-dc-xss" onerror="window.__dcXss=true"><h1 id="dc-xss">owned</h1>'

/** The hostile text is read as text: nothing of it ran, and no element of it is in the page. */
async function expectInert(page: Page): Promise<void> {
  await expect(page.locator('#dc-xss, img[src="x-dc-xss"]')).toHaveCount(0)
  expect(await page.evaluate(() => (window as unknown as { __dcXss?: unknown }).__dcXss)).toBeUndefined()
}

test.describe('Authoring, start refusals, content as text and reloads', () => {
  const stored: string[] = []

  // here, not in the tests: a test that ran out of time can no longer send a request
  test.afterEach(async ({ request }) => {
    for (const name of stored.splice(0)) await deleteStored(request, name)
  })

  test('a refused start says why: the text, a setting, a held topic and a body too large', async ({ page, request }) => {
    test.setTimeout(120_000)
    const slow = acmeCopy('acme-slow')
    const orders = acmeCopy('acme-orders')
    const startTask = page.getByRole('button', { name: 'Start task' })
    const panel = page.getByRole('tabpanel')
    const limit = page.getByLabel('Limit (entries, 1 or more)')
    let puts = 0
    page.on('request', (req) => {
      if (req.method() === 'PUT' && new URL(req.url()).pathname === '/tasks') puts++
    })

    try {
      await connectThroughUi(page)

      // 400 with diagnostics from the server: the workbench turns to Problems
      await openFile(page, 'broken', orders.text.replace(/\n {2}uses [^\n]*/, ''))
      await evidenceTab(page, 'Run')
      const refused = page.waitForResponse((res) => res.request().method() === 'PUT' && res.url().includes('/tasks'))
      await startTask.click()
      expect((await refused).status()).toBe(400)
      await expect(page.getByRole('tab', { name: /^Problems/ })).toHaveAttribute('aria-selected', 'true')
      await expect(page.getByLabel('Problems').getByText('spec.missing-uses')).toBeVisible()

      // a limit of 0 is refused before anything is sent
      await openFile(page, 'orders', orders.text)
      await evidenceTab(page, 'Run')
      await limit.fill('0')
      puts = 0
      await startTask.click()
      await expect(panel.getByRole('alert')).toContainText('Limit must be a whole number of 1 or more.')
      expect(puts).toBe(0)

      // 400 for a setting: the server's message, at the field it names
      await limit.fill('5')
      await page.route('**/tasks*', async (route) => {
        if (route.request().method() !== 'PUT') return route.continue()
        await route.fulfill({ status: 400, json: { message: 'Invalid setting limit: must be positive' } })
      })
      await startTask.click()
      await expect(panel.getByRole('alert')).toContainText('Invalid setting limit: must be positive')
      await expect(limit).toHaveAttribute('aria-invalid', 'true')
      await page.unroute('**/tasks*')

      // 413: said, and not sent again
      await limit.fill('')
      puts = 0
      await page.route('**/tasks*', async (route) => {
        if (route.request().method() !== 'PUT') return route.continue()
        await route.fulfill({ status: 413, json: { message: 'Request body exceeds 16 MiB' } })
      })
      await startTask.click()
      await expect(panel.getByRole('alert')).toContainText(
        'The specification is larger than the 16 MiB limit the server reads.',
      )
      expect(puts).toBe(1)
      await page.unroute('**/tasks*')

      // 409 from the server: the first run still holds the topic
      await openFile(page, 'slow', slow.text)
      await evidenceTab(page, 'Run')
      await startTask.click()
      await expect(page.getByRole('link', { name: 'Open task detail' })).toBeVisible()
      await startTask.click()
      await expect(panel.getByRole('alert')).toContainText('A running task already uses this topic.')
      await expect(page.getByRole('link', { name: 'Open running tasks' })).toBeVisible()
    } finally {
      await stopTasksOf(request, [slow.specificationId, orders.specificationId])
    }
  })

  test('a journey cannot be tried, and only a crawl has the field for an earlier crawl', async ({ page }) => {
    const previous = page.getByLabel('Compare with earlier crawl (previous topic)')
    await connectThroughUi(page)

    await openExample(page, 'Collect the orders of the Acme API behind its login')
    await evidenceTab(page, 'Run')
    await expect(page.getByRole('button', { name: 'Start task' })).toBeVisible()
    await expect(previous).toHaveCount(0)

    await openExample(page, 'Crawl the web site of Acme again')
    await evidenceTab(page, 'Run')
    await expect(previous).toBeVisible()

    await openExample(page, 'Export the orders of the Acme API and collect the file')
    await evidenceTab(page, 'Dry run')
    await page.getByLabel('Function', { exact: true }).selectOption('export')
    await expect(page.getByText('A dry run does not support a journey')).toBeVisible()
    await expect(page.getByRole('button', { name: 'Run dry run' })).toBeDisabled()
  })

  test("HTML in a source's answer, pasted or fetched, and in a tried page is shown as text", async ({ page }) => {
    const orders = acmeCopy('acme-orders')
    await connectThroughUi(page)
    await openFile(page, 'orders', orders.text)

    // a fetched answer that is HTML; the stand-in has none that is hostile, so this one is made up
    await page.route('**/specifications/probe*', async (route) => {
      await route.fulfill({
        status: 200,
        json: {
          function: 'orders',
          request: { method: 'GET', url: 'https://api.example.com/orders?page=1', headers: {} },
          response: {
            status: 200,
            finalUrl: 'https://api.example.com/orders?page=1',
            redirects: 0,
            headers: {},
            contentType: 'text/html',
            bytes: HOSTILE.length,
            truncated: false,
            body: HOSTILE,
            bodyBase64: null,
          },
          failure: null,
          diagnostics: [],
        },
      })
    })
    await evidenceTab(page, 'Sample')
    await page.getByRole('button', { name: 'Fetch one response' }).click()
    await expect(page.getByRole('tabpanel').locator('pre')).toContainText(HOSTILE)
    await expectInert(page)

    const answer = JSON.stringify({ orders: [{ id: 'A-XSS-1', status: HOSTILE }], nextPage: null })
    await page.getByRole('button', { name: 'Paste a response' }).click()
    await page.getByLabel('Response from the source').fill(answer)
    await page.getByRole('button', { name: 'Use this response' }).click()
    // the tree shows a long value cut, still as text
    await expect(page.getByRole('tabpanel').getByText('<script>window.__dcXss=true</script>').first()).toBeVisible()
    await expectInert(page)

    // the same answer through the server's dry run
    await page.getByRole('button', { name: 'Dry run on this response' }).click()
    await page.getByRole('button', { name: 'Run dry run' }).click()
    const result = page.getByLabel('Dry run result')
    await expect(result.getByText('A-XSS-1', { exact: true })).toBeVisible()
    await result.locator('summary').filter({ hasText: 'A-XSS-1' }).click()
    await expect(result.locator('pre').filter({ hasText: '<script>window.__dcXss=true</script>' })).toBeVisible()
    await expectInert(page)
  })

  test('the topic list keeps its filter when a topic is selected', async ({ page }) => {
    const names = Array.from({ length: 12 }, (_, index) => `acme-daily-${String(index).padStart(2, '0')}`)
    await page.route('**/topics', (route) => route.fulfill({ json: { topics: names.map((name) => ({ name })) } }))
    await page.route('**/topics/*/messages*', (route) =>
      route.fulfill({ json: { topic: 'acme-daily-11', messages: [], end: true, last: null, encrypted: false } }),
    )

    await connectThroughUi(page)
    await navigate(page, 'Content')
    const topics = page.getByRole('navigation', { name: 'Topics' })
    await topics.getByLabel('Filter topics').fill('daily-1')
    await expect(topics.getByRole('link')).toHaveText(['acme-daily-10', 'acme-daily-11'])
    await topics.getByRole('link', { name: 'acme-daily-11' }).click()
    await expect(page.getByRole('heading', { name: 'acme-daily-11', level: 1 })).toBeVisible()
    await expect(topics.getByLabel('Filter topics')).toHaveValue('daily-1')
    await expect(topics.getByRole('link')).toHaveCount(2)
  })

  test("HTML in a topic's content, position and manifest is shown as text", async ({ page }) => {
    // the topic is made up: the stand-in gives no hostile document
    const topic = 'e2e-hostile'
    const id = '0198c0de-0000-7000-8000-000000000001'
    const message = {
      id,
      position: HOSTILE,
      timestamp: '2026-12-23T10:00:00Z',
      contents: [
        { key: 'page', type: 'text/html', bytes: HOSTILE.length },
        { key: 'manifest.json', type: 'application/json', bytes: JSON.stringify({ url: HOSTILE }).length },
      ],
    }
    await page.route('**/topics', (route) => route.fulfill({ json: { topics: [{ name: topic }] } }))
    await page.route(`**/topics/${topic}/messages*`, (route) =>
      route.fulfill({
        json: { topic, messages: [message], end: true, last: { ...message, contents: undefined }, encrypted: false },
      }),
    )
    await page.route(`**/topics/${topic}/messages/${id}/content/**`, (route) =>
      route.fulfill({
        contentType: 'application/octet-stream',
        body: route.request().url().includes('manifest') ? JSON.stringify({ url: HOSTILE }) : HOSTILE,
      }),
    )

    await connectThroughUi(page)
    await navigate(page, 'Content')
    await page.getByRole('navigation', { name: 'Topics' }).getByRole('link', { name: topic }).click()
    await expect(page.locator('pre')).toContainText(HOSTILE)
    await expectInert(page)
    await page.getByRole('tab', { name: 'manifest.json' }).click()
    await page.getByRole('button', { name: 'text', exact: true }).click()
    await expect(page.locator('pre')).toContainText('<script>window.__dcXss=true</script>')
    await expectInert(page)
  })

  test('an Acme text is fetched from, tried, saved, listed, started and read in Content', async ({ page, request }) => {
    test.setTimeout(STORAGE_WAIT_MS + 90_000)
    const orders = acmeCopy('acme-orders')
    stored.push(orders.name)
    try {
      await connectThroughUi(page)
      await openFile(page, orders.name, orders.text)

      await evidenceTab(page, 'Sample')
      await page.getByRole('button', { name: 'Fetch one response' }).click()
      await expect(page.getByRole('tabpanel').getByText(/characters$/)).toBeVisible()
      await expect(page.getByRole('tabpanel').getByText('list of 4')).toBeVisible()

      await page.getByRole('button', { name: 'Dry run on this response' }).click()
      await page.getByRole('button', { name: 'Run dry run' }).click()
      await expect(page.getByLabel('Dry run result').getByText('A-1001', { exact: true })).toBeVisible()

      await page.getByRole('button', { name: 'Save', exact: true }).click()
      const dialog = page.getByRole('dialog', { name: 'Save on the server' })
      await dialog.getByLabel('Name').fill(orders.name)
      await dialog.getByRole('button', { name: 'Save' }).click()
      await expect(dialog).toBeHidden()
      await expect(page.getByText(`${orders.name}.dc`, { exact: true })).toBeVisible()

      await navigate(page, 'Specifications')
      await page
        .getByRole('navigation', { name: 'Stored specifications' })
        .getByRole('link', { name: orders.name })
        .click()
      await expect(page.getByRole('heading', { name: orders.specificationId, level: 1 })).toBeVisible()
      await page.getByRole('button', { name: 'Run', exact: true }).click()

      await page.getByLabel('Limit (entries, 1 or more)').fill('3')
      await page.getByRole('button', { name: 'Start task' }).click()
      await expect(page.getByRole('tabpanel').getByRole('status').filter({ hasText: /Started/ })).toBeVisible()

      // the topic is listed as soon as its task has started; its entries once the storage has written them
      await navigate(page, 'Content')
      await page.getByRole('navigation', { name: 'Topics' }).getByRole('link', { name: orders.topic }).click()
      await page.getByLabel('follow').check()
      const stream = page.locator('ol.stream-rail')
      await expect(stream.getByRole('button', { name: /A-1001/ })).toBeVisible({ timeout: STORAGE_WAIT_MS })
      await expect(stream.getByRole('button')).toHaveCount(3)
      await stream.getByRole('button', { name: /A-1001/ }).click()
      await expect(page.getByRole('tablist', { name: 'Contents' }).getByRole('tab', { name: 'order' })).toBeVisible()
      await expect(page.getByRole('group', { name: 'Show as' })).toBeVisible()
      await expect.poll(async () => (await workerOf(request, orders.specificationId))?.status).toBe('COMPLETED')
    } finally {
      await stopTasksOf(request, [orders.specificationId])
    }
  })

  test('every route reloads with no console error and no request to another origin', async ({ page, request }) => {
    test.setTimeout(STORAGE_WAIT_MS + 90_000)
    const expectedOrigin = new URL(UI_BASE_URL).origin
    const externalRequests: string[] = []
    const consoleErrors: string[] = []
    const pageErrors: string[] = []
    page.on('request', (req) => {
      const url = new URL(req.url())
      if (url.protocol.startsWith('http') && url.origin !== expectedOrigin) externalRequests.push(req.url())
    })
    page.on('console', (msg) => {
      if (msg.type() === 'error') consoleErrors.push(`${msg.text()} ${msg.location().url}`)
    })
    page.on('pageerror', (err) => pageErrors.push(String(err)))

    const seeded = await seedRun(request)
    stored.push(seeded.name)
    await connectThroughUi(page, { rememberInTab: true })

    const level1 = (name: string) => page.getByRole('heading', { name, level: 1 })
    const routes = [
      { path: '/ui/', shows: level1('How does the source provide its data?') },
      { path: '/ui/author', shows: level1('Untitled specification') },
      { path: '/ui/author/draft', shows: level1('Draft from an API document') },
      { path: '/ui/specifications', shows: page.getByRole('link', { name: seeded.name }) },
      { path: `/ui/specifications/${seeded.name}`, shows: level1(seeded.specificationId) },
      { path: '/ui/content', shows: page.getByRole('link', { name: seeded.topic }) },
      { path: `/ui/content/${seeded.topic}`, shows: page.getByRole('tablist', { name: 'Contents' }) },
      { path: '/ui/tasks', shows: page.getByRole('link', { name: seeded.specificationId }) },
      { path: `/ui/tasks/${seeded.taskId}`, shows: level1(seeded.specificationId) },
      { path: '/ui/hosts', shows: level1('Hosts') },
      { path: '/ui/server', shows: page.getByTestId('host-state-store-card') },
      { path: '/ui/server/topics', shows: level1('Topic maintenance') },
    ]

    for (const route of routes) {
      for (const load of ['open', 'reload'] as const) {
        const started = performance.now()
        if (load === 'open') await page.goto(route.path, { waitUntil: 'domcontentloaded' })
        else await page.reload({ waitUntil: 'domcontentloaded' })
        await expect(route.shows).toBeVisible()
        expect(performance.now() - started, `${load} of ${route.path} takes under 1 s`).toBeLessThan(1_000)
      }
    }

    expect(consoleErrors).toEqual([])
    expect(pageErrors).toEqual([])
    expect(externalRequests).toEqual([])
  })
})
