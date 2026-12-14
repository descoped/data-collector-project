import { mkdirSync } from 'node:fs'
import { join } from 'node:path'
import { expect, test, type APIRequestContext, type Page } from '@playwright/test'
import { UI_BASE_URL, connectThroughUi, readBearerToken } from './fixtures/stack'

const SCREENSHOT_DIR = process.env.DC_SCREENSHOT_DIR

async function maybeScreenshot(page: Page, filename: string): Promise<void> {
  if (!SCREENSHOT_DIR) return
  mkdirSync(SCREENSHOT_DIR, { recursive: true })
  await page.screenshot({ path: join(SCREENSHOT_DIR, filename), fullPage: true })
}

async function openAcmeFromGallery(page: Page, specId: string): Promise<void> {
  await page.getByRole('button', { name: 'Acme gallery' }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog).toBeVisible()
  await expect(dialog.getByText('11 bundled Acme specifications')).toBeVisible()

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

async function cleanupServerState(request: APIRequestContext, token: string): Promise<void> {
  const headers = { Authorization: `Bearer ${token}` }

  // Cancel any leftover running tasks so the demo starts cleanly
  const tasksRes = await request.get('/tasks', { headers })
  if (tasksRes.ok()) {
    const running = (await tasksRes.json()) as Array<{ 'task-id': string }>
    for (const task of running) {
      await request.delete(`/tasks/${task['task-id']}`, { headers })
    }
    if (running.length > 0) {
      await expect
        .poll(
          async () => {
            const res = await request.get('/tasks', { headers })
            const list = (await res.json()) as unknown[]
            return list.length
          },
          { timeout: 15_000 },
        )
        .toBe(0)
    }
  }

  // Clear any leftover host block on api.example.com (404/409 ignored)
  await request.delete('/limits/api.example.com', { headers })
}

test.describe('Full 10-step Acme demo end-to-end (FR-01..16, FR-27..29, FR-33..35, FR-39)', () => {
  test('walks through all 10 Acme steps against the live dc + Acme stack', async ({ page, request }) => {
    test.setTimeout(180_000)

    const token = readBearerToken()
    await cleanupServerState(request, token)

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

    // Step 1: Connect via proxy with real bearer-token -> Overview shows UP, Alive, Ready
    await connectThroughUi(page)
    await expect(page.getByRole('heading', { name: 'Overview' })).toBeVisible()
    await expect(page.getByText('Server UP')).toBeVisible()
    await expect(page.getByText('Alive', { exact: true }).first()).toBeVisible()
    await expect(page.getByText('Ready', { exact: true }).first()).toBeVisible()
    await maybeScreenshot(page, '01-overview.png')

    // Step 2: Open acme-orders from Acme gallery & verify Monaco + Shiki highlighting
    await page.getByRole('link', { name: 'Editor', exact: true }).click()
    await expect(page.getByRole('heading', { name: 'Specification editor' })).toBeVisible()
    await expect(page.getByTestId('monaco-spec-editor').locator('.monaco-editor')).toBeVisible({
      timeout: 20_000,
    })

    await openAcmeFromGallery(page, 'acme-orders')
    await expect(page.getByText('AcmeOrders', { exact: true }).first()).toBeVisible()

    // Verify Shiki/Monaco syntax highlighting produced multiple distinct token classes
    await expect
      .poll(
        async () =>
          page.evaluate(() => {
            const spans = document.querySelectorAll('[data-testid="monaco-spec-editor"] .view-lines span[class*="mtk"]')
            const classes = new Set<string>()
            spans.forEach((s) => {
              s.className.split(/\s+/).forEach((c) => {
                if (c.startsWith('mtk')) classes.add(c)
              })
            })
            return classes.size
          }),
        { timeout: 10_000 },
      )
      .toBeGreaterThanOrEqual(2)

    // Auto-check (1 s debounce) reports Valid
    const problemsPanel = page.getByLabel('Problems')
    await expect(problemsPanel.getByText('Valid', { exact: true })).toBeVisible({ timeout: 10_000 })
    await expect(problemsPanel.getByText('No problems found.')).toBeVisible()

    // Step 3: Plant a mistake (remove uses line) -> Invalid with spec.missing-uses, click jump, click code -> /ui/language?code=...
    const invalidAcmeOrders = [
      'specification AcmeOrders "Collect the orders of the Acme API" {',
      '  topic "acme-orders"',
      '',
      '  source "https://api.example.com" {',
      '    header accept = "application/json"',
      '  }',
      '',
      '  feed orders "/orders?page=${page}" {',
      '    start page = 1',
      "    items jq '.orders[]' key jq '.id' {",
      '      store order',
      '    }',
      "    next page = jq '.nextPage'",
      '  }',
      '}',
    ].join('\n')

    await replaceMonacoContent(page, invalidAcmeOrders)
    await expect(problemsPanel.getByText('Invalid', { exact: true })).toBeVisible({ timeout: 10_000 })
    const missingUsesLink = problemsPanel.getByRole('link', { name: 'spec.missing-uses' }).first()
    await expect(missingUsesLink).toBeVisible()

    // Click diagnostic line button -> jumps cursor and focuses Monaco editor
    await problemsPanel.getByRole('button', { name: /^Line \d+/ }).first().click()
    await expect(page.getByTestId('monaco-spec-editor').locator('.monaco-editor.focused')).toBeVisible()

    // Click diagnostic code link -> opens /ui/language?code=spec.missing-uses and highlights the code
    await missingUsesLink.click()
    await expect(page).toHaveURL(/\/ui\/language\?.*code=spec\.missing-uses/)
    await expect(page.getByRole('heading', { name: 'Language reference' })).toBeVisible()
    const highlightedCode = page.locator('#code-spec\\.missing-uses[data-highlighted="true"]')
    await expect(highlightedCode).toBeVisible({ timeout: 10_000 })
    await expect(highlightedCode.getByText('Linked code')).toBeVisible()

    // Step 4: Restore valid acme-orders -> Valid
    await page.getByRole('link', { name: 'Editor', exact: true }).click()
    await expect(page.getByRole('heading', { name: 'Specification editor' })).toBeVisible()
    await openAcmeFromGallery(page, 'acme-orders')
    await expect(page.getByLabel('Problems').getByText('Valid', { exact: true })).toBeVisible({
      timeout: 10_000,
    })

    // Step 5: Dry run orders against paired saved answer api/orders/1.json
    await page.getByRole('tab', { name: 'Dry run' }).click()
    await expect(page.getByLabel('Function to try')).toHaveValue('orders')
    await expect(page.getByLabel('Paired Acme answer')).toContainText('api/orders/1.json')
    await page.getByRole('button', { name: 'Run dry run' }).click()

    const dryRunResult = page.getByLabel('Dry run result')
    await expect(dryRunResult).toBeVisible({ timeout: 15_000 })
    await expect(dryRunResult.getByText('Outgoing request')).toBeVisible()
    await expect(dryRunResult.getByText('https://api.example.com/orders?page=1')).toBeVisible()
    await expect(dryRunResult.getByText('A-1001', { exact: true })).toBeVisible()
    await expect(dryRunResult.getByText('order', { exact: true }).first()).toBeVisible()
    await expect(dryRunResult.getByText('next: 2', { exact: true })).toBeVisible()
    await expect(dryRunResult.getByText('Host limits preview')).toBeVisible()
    await expect(dryRunResult.getByText('api.example.com', { exact: true })).toBeVisible()
    await maybeScreenshot(page, '02-editor-monaco-dryrun.png')

    // Step 6: Start acme-orders with limit=10 (fast task ends < 1 s) -> found and shown COMPLETED in history
    await page.getByRole('tab', { name: 'Start task' }).click()
    await page.getByLabel('Limit (entries, 1 or more)').fill('10')
    await page.getByRole('button', { name: 'Start task' }).click()

    const startOutcome = page.getByRole('status').filter({ hasText: /Started/ }).first()
    await expect(startOutcome).toBeVisible({ timeout: 15_000 })
    await expect(startOutcome).not.toContainText('not found')

    await page.getByRole('link', { name: 'Tasks', exact: true }).click()
    await expect(page.getByRole('heading', { name: 'Tasks', exact: true })).toBeVisible()
    const ordersHistoryRow = page
      .locator('tbody tr')
      .filter({ hasText: 'AcmeOrders' })
      .filter({ hasText: 'COMPLETED' })
      .first()
    await expect(ordersHistoryRow).toBeVisible({ timeout: 15_000 })

    // Step 7: Start acme-slow -> running Tasks with live duration -> Task Detail -> Stop -> CANCELED -> Run again -> completes
    await page.getByRole('link', { name: 'Editor', exact: true }).click()
    await openAcmeFromGallery(page, 'acme-slow')
    await page.getByRole('tab', { name: 'Start task' }).click()
    await page.getByRole('button', { name: 'Start task' }).click()
    await expect(page.getByRole('link', { name: 'Open task detail' })).toBeVisible({ timeout: 15_000 })

    // Verify in Running Tasks table with live duration
    await page.getByRole('link', { name: 'Tasks', exact: true }).click()
    const runningCard = page.locator('div').filter({ has: page.getByText('Running tasks', { exact: true }) }).first()
    const runningSlowRow = page.locator('tbody tr').filter({ hasText: 'AcmeOrdersFrom' }).filter({ hasText: 'RUNNING' }).first()
    await expect(runningSlowRow).toBeVisible({ timeout: 15_000 })
    await expect(runningSlowRow.getByText(/\d+s|ms/)).toBeVisible()

    // Open Task Detail (request counts & content stream visible)
    await runningSlowRow.getByRole('link', { name: 'Details' }).click()
    await expect(page.getByRole('heading', { name: 'AcmeOrdersFrom' })).toBeVisible()
    await expect(page.getByText('Request metrics')).toBeVisible()
    await expect(page.getByText('Content stream')).toBeVisible()
    await expect(page.getByText('acme-orders-from', { exact: true })).toBeVisible({ timeout: 15_000 })

    // Wait until page 1 has published positions before stopping so resume genuinely continues
    // (acme-slow has `at most 2 per minute` = 30s spacing after the preceding acme-orders run on api.example.com).
    await expect
      .poll(
        async () => {
          const text = await page
            .locator('dt', { hasText: 'Published positions' })
            .locator('~ dd')
            .first()
            .innerText()
          return Number.parseInt(text.replace(/,/g, ''), 10) || 0
        },
        { timeout: 45_000 },
      )
      .toBeGreaterThanOrEqual(4)

    // Stop via confirmation dialog naming target
    await page.getByRole('button', { name: 'Stop', exact: true }).click()
    const stopDialog = page.getByRole('alertdialog')
    await expect(stopDialog).toBeVisible()
    await expect(stopDialog).toContainText('AcmeOrdersFrom')
    await stopDialog.getByRole('button', { name: 'Stop task' }).click()
    await expect(stopDialog).toBeHidden({ timeout: 15_000 })

    // Leaves running list and shows CANCELED in History
    await page.getByRole('link', { name: 'Tasks', exact: true }).click()
    await expect(page.getByText('No task is running')).toBeVisible({ timeout: 15_000 })
    const canceledRow = page
      .locator('tbody tr')
      .filter({ hasText: 'AcmeOrdersFrom' })
      .filter({ hasText: 'CANCELED' })
      .first()
    await expect(canceledRow).toBeVisible({ timeout: 15_000 })

    // Click "Run again" -> fills spec & shows resume hint -> completes with no repeated positions
    await canceledRow.getByRole('button', { name: 'Run again' }).click()
    await expect(page.getByRole('heading', { name: 'Specification editor' })).toBeVisible()
    await expect(page.getByText('This run goes on where the last one ended')).toBeVisible()
    await expect(page.getByText('AcmeOrdersFrom', { exact: true }).first()).toBeVisible()

    // Cap resumed run at 1 entry so page 2 finishes quickly after spacing without waiting for page 3
    await page.getByLabel('Limit (entries, 1 or more)').fill('1')
    await page.getByRole('button', { name: 'Start task' }).click()
    await expect(page.getByRole('status').filter({ hasText: /Started/ }).first()).toBeVisible({
      timeout: 15_000,
    })

    // Wait for resumed AcmeOrdersFrom run to complete (page 1 re-checked + 30s spacing + page 2)
    await page.getByRole('link', { name: 'Tasks', exact: true }).click()
    await expect(
      page
        .locator('tbody tr')
        .filter({ hasText: 'AcmeOrdersFrom' })
        .filter({ hasText: 'COMPLETED' })
        .first(),
    ).toBeVisible({ timeout: 60_000 })
    // Verify running card reference used cleanly
    await expect(runningCard).toBeVisible()

    // Step 8: Start acme-orders-limits & check Hosts; start acme-reports -> observe 429 pause & 451 block -> Clear block
    await page.getByRole('link', { name: 'Editor', exact: true }).click()
    await openAcmeFromGallery(page, 'acme-orders-limits')
    await page.getByRole('tab', { name: 'Start task' }).click()
    await page.getByRole('button', { name: 'Start task' }).click()
    await expect(page.getByRole('status').filter({ hasText: /Started/ }).first()).toBeVisible({
      timeout: 15_000,
    })

    await page.getByRole('link', { name: 'Hosts', exact: true }).click()
    await expect(page.getByRole('heading', { name: 'Hosts' })).toBeVisible()
    const acmeHostCard = page.getByRole('region', { name: 'Host api.example.com' })
    await expect(acmeHostCard).toBeVisible({ timeout: 15_000 })
    await expect(acmeHostCard.getByText('4', { exact: true }).first()).toBeVisible()
    await expect(acmeHostCard.getByText('100 ms')).toBeVisible()
    await expect(acmeHostCard.getByText('1m', { exact: true })).toBeVisible()
    await expect(acmeHostCard.getByText('24h', { exact: true })).toBeVisible()

    // Start acme-reports (triggers 429 Retry-After: 3 pause and 451 block on /partners/P-1)
    await page.getByRole('link', { name: 'Editor', exact: true }).click()
    await openAcmeFromGallery(page, 'acme-reports')
    await page.getByRole('tab', { name: 'Start task' }).click()
    // Click Start and immediately jump to Hosts so we catch the 3-second 429 pause and subsequent 451 block
    const startReqPromise = page.waitForResponse(
      (res) => res.url().includes('/tasks') && res.request().method() === 'PUT',
    )
    await page.getByRole('button', { name: 'Start task' }).click()
    const startResp = await startReqPromise
    expect(startResp.status()).toBe(201)

    await page.getByRole('link', { name: 'Hosts', exact: true }).click()
    await expect(acmeHostCard).toBeVisible({ timeout: 15_000 })

    // Observe either the 429 Paused countdown first or go straight to BLOCKED once 451 fires
    // (acme-orders-limits and acme-reports share api.example.com's 1m budget & spacing, so allow 45s).
    let sawPause = false
    let sawBlock = false
    const observeDeadline = Date.now() + 45_000
    while (Date.now() < observeDeadline && !sawBlock) {
      if (!sawPause) {
        const pausedVisible = await acmeHostCard
          .getByText(/Paused\s+\d/)
          .first()
          .isVisible()
          .catch(() => false)
        if (pausedVisible) {
          sawPause = true
        }
      }
      const blockedVisible = await acmeHostCard
        .getByText(/BLOCKED/)
        .first()
        .isVisible()
        .catch(() => false)
      if (blockedVisible) {
        sawBlock = true
        break
      }
      await page.waitForTimeout(250)
    }
    expect(sawBlock, 'Expected api.example.com to show BLOCKED badge after 451 from /partners/P-1').toBe(true)
    await maybeScreenshot(page, '03-hosts-blocked.png')

    // Clear block via confirmation dialog naming api.example.com
    await acmeHostCard.getByRole('button', { name: 'Clear block for api.example.com' }).click()
    const clearDialog = page.getByRole('alertdialog')
    await expect(clearDialog).toBeVisible()
    await expect(clearDialog).toContainText('api.example.com')
    await clearDialog.getByRole('button', { name: 'Clear block' }).click()
    await expect(clearDialog).toBeHidden({ timeout: 10_000 })
    await expect(page.getByText('Cleared block and holds for api.example.com.')).toBeVisible({
      timeout: 10_000,
    })
    await expect(acmeHostCard.getByText('Open', { exact: true })).toBeVisible({ timeout: 10_000 })

    // Step 9: Topics integrity check on acme-orders (FR-33 warning + Cancel + Confirm -> green "No duplicates")
    await page.getByRole('link', { name: 'Topics', exact: true }).click()
    await expect(page.getByRole('heading', { name: 'Topics', level: 1 })).toBeVisible()

    await page.getByLabel('Topic name').fill('acme-orders')
    await page.getByRole('button', { name: 'Check', exact: true }).click()

    // Verify FR-33 dumped-topic warning dialog appears first and Cancel works
    const warnDialog = page.getByRole('alertdialog')
    await expect(warnDialog).toBeVisible()
    await expect(warnDialog).toContainText('acme-orders')
    await expect(warnDialog).toContainText('stops those files from being written until the server restarts')
    await warnDialog.getByRole('button', { name: 'Cancel' }).click()
    await expect(warnDialog).toBeHidden()

    // Confirm integrity check on acme-orders
    await page.getByRole('button', { name: 'Check', exact: true }).click()
    await expect(warnDialog).toBeVisible()
    await warnDialog.getByRole('button', { name: 'Confirm' }).click()
    await expect(warnDialog).toBeHidden({ timeout: 15_000 })

    await expect(page.getByText('No duplicates', { exact: true })).toBeVisible({ timeout: 20_000 })
    const checkedOrdersCount = await page
      .locator('dt', { hasText: 'Checked positions' })
      .locator('~ dd')
      .first()
      .innerText()
    // With limit=10 on 4-item pages: count starts at -1, +1 per items step (2) + 8 entries = 10 -> exactly 8 positions.
    expect(Number.parseInt(checkedOrdersCount.replace(/,/g, ''), 10)).toBeGreaterThanOrEqual(8)

    // Also integrity-check acme-orders-from to prove Stop + Run again produced zero duplicates
    await page.getByLabel('Topic name').fill('acme-orders-from')
    await page.getByRole('button', { name: 'Check', exact: true }).click()
    await expect(warnDialog).toBeVisible()
    await warnDialog.getByRole('button', { name: 'Confirm' }).click()
    await expect(warnDialog).toBeHidden({ timeout: 15_000 })
    await expect(page.getByText('No duplicates', { exact: true })).toBeVisible({ timeout: 20_000 })

    // Step 10: Server screen (host-state store card, modules table, configuration keys with **** only)
    await page.getByRole('link', { name: 'Server', exact: true }).click()
    await expect(page.getByRole('heading', { name: 'Server', level: 1 })).toBeVisible()
    await expect(page.getByTestId('host-state-store-card')).toBeVisible()
    await expect(
      page.getByTestId('host-state-store-card').getByText('Reachable', { exact: true }).first(),
    ).toBeVisible()
    await expect(page.getByText('Loaded modules', { exact: true })).toBeVisible()
    await expect(page.getByText('io.descoped.dc').first()).toBeVisible()

    // Configuration tab shows keys with **** only
    await expect(page.getByRole('tab', { name: 'Configuration' })).toHaveAttribute('aria-selected', 'true')
    const configTable = page.locator('table').filter({ hasText: 'Key' }).last()
    await expect(configTable).toBeVisible({ timeout: 10_000 })
    const configValueCells = await configTable.locator('tbody tr td:nth-child(2)').allInnerTexts()
    expect(configValueCells.length).toBeGreaterThan(0)
    for (const cellText of configValueCells) {
      expect(cellText.trim()).toBe('****')
    }

    // Guided Demo screen (/ui/demo): renders all 10 steps and reflects completed state
    await page.getByRole('link', { name: 'Acme demo', exact: true }).click()
    await expect(page.getByRole('heading', { name: 'Acme guided demo' })).toBeVisible()
    const stepsList = page.getByRole('list', { name: 'Acme demo steps' })
    await expect(stepsList.locator('> li')).toHaveCount(10)
    // Auto-detected steps from our real run (Steps 1, 2, 6, 7, 8, 9, 10)
    await expect(stepsList.getByText('Done (detected)').first()).toBeVisible({ timeout: 10_000 })
    const autoDoneCount = await stepsList.getByText('Done (detected)').count()
    expect(autoDoneCount).toBeGreaterThanOrEqual(6)
    await maybeScreenshot(page, '04-guided-demo.png')

    // Zero console errors, zero uncaught page errors, zero external origin requests
    expect(consoleErrors).toEqual([])
    expect(pageErrors).toEqual([])
    expect(externalRequests).toEqual([])
  })
})
