import { expect, test, type Page } from '@playwright/test'
import { UI_BASE_URL, connectThroughUi, readAcmeClientSecret, readBearerToken } from './fixtures/stack'

const ACME_ACCESS_TOKEN = 'made-up-access-token-of-the-acme-stand-in'

interface LeakFinding {
  where: string
  secretLabel: string
}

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

function scanString(
  haystack: string,
  where: string,
  secrets: Array<{ label: string; value: string }>,
  findings: LeakFinding[],
): void {
  if (!haystack) return
  for (const secret of secrets) {
    if (secret.value && haystack.includes(secret.value)) {
      findings.push({ where, secretLabel: secret.label })
    }
  }
}

async function scanPageSurface(
  page: Page,
  screenName: string,
  secrets: Array<{ label: string; value: string }>,
  findings: LeakFinding[],
): Promise<void> {
  const snapshot = await page.evaluate(() => {
    const ls: Record<string, string> = {}
    for (let i = 0; i < window.localStorage.length; i++) {
      const k = window.localStorage.key(i)
      if (k !== null) ls[k] = window.localStorage.getItem(k) ?? ''
    }
    const ss: Record<string, string> = {}
    for (let i = 0; i < window.sessionStorage.length; i++) {
      const k = window.sessionStorage.key(i)
      if (k !== null) ss[k] = window.sessionStorage.getItem(k) ?? ''
    }
    return {
      innerText: document.body.innerText,
      innerHTML: document.documentElement.innerHTML,
      href: window.location.href,
      cookie: document.cookie,
      localStorage: JSON.stringify(ls),
      sessionStorage: JSON.stringify(ss),
    }
  })

  scanString(snapshot.innerText, `${screenName}:DOM.innerText`, secrets, findings)
  scanString(snapshot.innerHTML, `${screenName}:DOM.innerHTML`, secrets, findings)
  scanString(snapshot.href, `${screenName}:URL`, secrets, findings)
  scanString(snapshot.cookie, `${screenName}:document.cookie`, secrets, findings)
  scanString(snapshot.localStorage, `${screenName}:localStorage`, secrets, findings)
  scanString(snapshot.sessionStorage, `${screenName}:sessionStorage`, secrets, findings)

  // FR-47: Never persist specification text in browser storage
  expect(snapshot.localStorage, `Specification text in localStorage on ${screenName}`).not.toContain(
    'specification ',
  )
  expect(snapshot.sessionStorage, `Specification text in sessionStorage on ${screenName}`).not.toContain(
    'specification ',
  )
}

test.describe('Secret leak audit across every screen after running acme-orders-oauth (FR-45, FR-46, FR-47)', () => {
  test('zero occurrences of acme-client-secret, Acme access token, or bearer-token across DOM, storage, cookies, URLs, console, and network', async ({
    page,
  }) => {
    test.setTimeout(120_000)

    const acmeClientSecret = readAcmeClientSecret()
    const bearerToken = readBearerToken()
    const basicAuthEncoded = Buffer.from(`dc-collector:${acmeClientSecret}`, 'utf8').toString('base64')
    const expectedOrigin = new URL(UI_BASE_URL).origin

    const secrets = [
      { label: 'acme-client-secret', value: acmeClientSecret },
      { label: 'acme-access-token', value: ACME_ACCESS_TOKEN },
      { label: 'bearer-token', value: bearerToken },
      { label: 'acme-basic-auth', value: basicAuthEncoded },
    ]

    const findings: LeakFinding[] = []
    const badAuthOrigins: string[] = []
    const responseScans: Promise<void>[] = []

    page.on('console', (msg) => {
      scanString(msg.text(), `console.${msg.type()}`, secrets, findings)
    })

    page.on('request', (req) => {
      const url = new URL(req.url())
      scanString(req.url(), `request.url(${req.method()})`, secrets, findings)

      const headers = req.headers()
      for (const [name, value] of Object.entries(headers)) {
        if (name.toLowerCase() === 'authorization') {
          // Bearer token is allowed ONLY in the Authorization header sent to the dc origin
          if (url.origin !== expectedOrigin) {
            badAuthOrigins.push(`${req.method()} ${req.url()}`)
          }
          // Even in Authorization header, acmeClientSecret and ACME_ACCESS_TOKEN must never appear
          scanString(
            value,
            `request.header.authorization(${req.url()})`,
            secrets.filter((s) => s.label !== 'bearer-token'),
            findings,
          )
        } else {
          scanString(value, `request.header.${name}(${req.url()})`, secrets, findings)
        }
      }

      const postData = req.postData()
      if (postData) {
        scanString(postData, `request.body(${req.method()} ${req.url()})`, secrets, findings)
      }
    })

    page.on('response', (res) => {
      scanString(res.url(), `response.url(${res.status()})`, secrets, findings)
      for (const [name, value] of Object.entries(res.headers())) {
        scanString(value, `response.header.${name}(${res.url()})`, secrets, findings)
      }
      const contentType = res.headers()['content-type'] ?? ''
      if (
        contentType.includes('json') ||
        contentType.includes('text') ||
        contentType.includes('javascript')
      ) {
        responseScans.push(
          res
            .text()
            .then((body) => {
              scanString(body, `response.body(${res.status()} ${res.url()})`, secrets, findings)
            })
            .catch(() => {
              // Redirects or empty bodies may not have readable response text
            }),
        )
      }
    })

    // Ensure api.example.com has no leftover block from an earlier spec before running acme-orders-oauth.
    await page.request
      .delete('/limits/api.example.com', {
        headers: { Authorization: `Bearer ${bearerToken}` },
      })
      .catch(() => undefined)

    // Connect without rememberInTab so bearer-token must not exist in sessionStorage either
    await connectThroughUi(page)
    await scanPageSurface(page, 'Overview (initial)', secrets, findings)

    // Open acme-orders-oauth, start it against live Acme OAuth stand-in, and verify it completes
    await page.getByRole('link', { name: 'Editor', exact: true }).click()
    await expect(page.getByTestId('monaco-spec-editor').locator('.monaco-editor')).toBeVisible({
      timeout: 20_000,
    })
    await openAcmeFromGallery(page, 'acme-orders-oauth')
    await page.getByRole('tab', { name: 'Start task' }).click()
    await page.getByRole('button', { name: 'Start task' }).click()
    await expect(page.getByRole('status').filter({ hasText: /Started/ }).first()).toBeVisible({
      timeout: 15_000,
    })

    // Also run a Dry run of acme-orders-oauth
    await page.getByRole('tab', { name: 'Dry run' }).click()
    await page.getByRole('button', { name: 'Run dry run' }).click()
    await expect(page.getByLabel('Dry run result')).toBeVisible({ timeout: 15_000 })
    await scanPageSurface(page, 'Editor + Dry run (acme-orders-oauth)', secrets, findings)

    // Visit Tasks and wait for AcmeOrdersOAuth to appear COMPLETED in History
    await page.getByRole('link', { name: 'Tasks', exact: true }).click()
    const oauthRow = page
      .locator('tbody tr')
      .filter({ hasText: 'AcmeOrdersOAuth' })
      .filter({ hasText: 'COMPLETED' })
      .first()
    await expect(oauthRow).toBeVisible({ timeout: 20_000 })
    await scanPageSurface(page, 'Tasks', secrets, findings)

    // Open Task Detail for the OAuth run
    await oauthRow.getByRole('link', { name: 'AcmeOrdersOAuth' }).click()
    await expect(page.getByRole('heading', { name: 'AcmeOrdersOAuth' })).toBeVisible()
    await expect(page.getByText('acme-orders-oauth', { exact: true })).toBeVisible({ timeout: 10_000 })
    await scanPageSurface(page, 'Task Detail (AcmeOrdersOAuth)', secrets, findings)

    // Overview after OAuth run
    await page.getByRole('link', { name: 'Overview', exact: true }).click()
    await expect(page.getByRole('heading', { name: 'Overview' })).toBeVisible()
    await scanPageSurface(page, 'Overview (post-OAuth)', secrets, findings)

    // Draft
    await page.getByRole('link', { name: 'Draft', exact: true }).click()
    await expect(page.getByRole('heading', { name: 'Draft specification' })).toBeVisible()
    await scanPageSurface(page, 'Draft', secrets, findings)

    // Language
    await page.getByRole('link', { name: 'Language', exact: true }).click()
    await expect(page.getByRole('heading', { name: 'Language reference' })).toBeVisible()
    await expect(page.getByRole('list', { name: 'Language features' })).toBeVisible({ timeout: 10_000 })
    await scanPageSurface(page, 'Language', secrets, findings)

    // Hosts (now includes api.example.com and login.example.com)
    await page.getByRole('link', { name: 'Hosts', exact: true }).click()
    await expect(page.getByRole('heading', { name: 'Hosts' })).toBeVisible()
    await scanPageSurface(page, 'Hosts', secrets, findings)

    // Metrics
    await page.getByRole('link', { name: 'Metrics', exact: true }).click()
    await expect(page.getByRole('heading', { name: 'Metrics' })).toBeVisible()
    await scanPageSurface(page, 'Metrics', secrets, findings)

    // Topics (Integrity, Recovery, Content tabs)
    await page.getByRole('link', { name: 'Topics', exact: true }).click()
    await expect(page.getByRole('heading', { name: 'Topics' })).toBeVisible()
    await scanPageSurface(page, 'Topics (Integrity)', secrets, findings)
    await page.getByRole('tab', { name: 'Recovery' }).click()
    await scanPageSurface(page, 'Topics (Recovery)', secrets, findings)
    await page.getByRole('tab', { name: 'Topic content' }).click()
    await scanPageSurface(page, 'Topics (Content)', secrets, findings)

    // Server (including ?config, ?contexts, ?runtime, ?threads)
    await page.getByRole('link', { name: 'Server', exact: true }).click()
    await expect(page.getByRole('heading', { name: 'Server' })).toBeVisible()
    await expect(page.getByTestId('host-state-store-card')).toBeVisible({ timeout: 10_000 })
    // Verify Configuration tab (?config) shows acme-client-secret bound name if configured and **** only
    await expect(page.getByRole('tab', { name: 'Configuration' })).toHaveAttribute('aria-selected', 'true')
    await expect(page.getByText('every value masked')).toBeVisible({ timeout: 10_000 })
    await scanPageSurface(page, 'Server (Configuration ?config)', secrets, findings)

    await page.getByRole('tab', { name: 'Contexts' }).click()
    await expect(page.getByText(/registered controller context/)).toBeVisible({ timeout: 10_000 })
    await scanPageSurface(page, 'Server (Contexts)', secrets, findings)

    await page.getByRole('tab', { name: 'Runtime' }).click()
    await expect(page.getByText('Available processors')).toBeVisible({ timeout: 10_000 })
    await scanPageSurface(page, 'Server (Runtime)', secrets, findings)

    await page.getByRole('tab', { name: 'Threads' }).click()
    await expect(page.getByText(/groups ·/)).toBeVisible({ timeout: 10_000 })
    await scanPageSurface(page, 'Server (Threads)', secrets, findings)

    // Guided Demo
    await page.getByRole('link', { name: 'Acme demo', exact: true }).click()
    await expect(page.getByRole('heading', { name: 'Acme guided demo' })).toBeVisible()
    await scanPageSurface(page, 'Demo', secrets, findings)

    // Wait for all captured network response body scans to settle
    await Promise.all(responseScans)

    expect(badAuthOrigins, 'Authorization header sent to non-dc origin').toEqual([])
    expect(findings, 'Secret values leaked in DOM, storage, cookies, URLs, console, or network').toEqual([])
  })
})
