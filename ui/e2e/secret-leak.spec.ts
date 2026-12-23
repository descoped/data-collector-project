import { expect, test, type Page } from '@playwright/test'
import {
  STORAGE_WAIT_MS,
  UI_BASE_URL,
  acmeCopy,
  authHeaders,
  connectThroughUi,
  deleteStored,
  evidenceTab,
  expectEditor,
  navigate,
  openFile,
  readAcmeClientSecret,
  readBearerToken,
  waitForEntries,
  workerOf,
} from './fixtures/stack'

const ACME_ACCESS_TOKEN = 'made-up-access-token-of-the-acme-stand-in'

interface Secret {
  label: string
  value: string
}

interface LeakFinding {
  where: string
  secretLabel: string
}

function scanString(haystack: string, where: string, secrets: Secret[], findings: LeakFinding[]): void {
  for (const secret of secrets) {
    if (secret.value && haystack.includes(secret.value)) {
      findings.push({ where, secretLabel: secret.label })
    }
  }
}

async function scanPageSurface(page: Page, screen: string, secrets: Secret[], findings: LeakFinding[]): Promise<void> {
  const snapshot = await page.evaluate(() => ({
    innerText: document.body.innerText,
    innerHTML: document.documentElement.innerHTML,
    values: Array.from(document.querySelectorAll('input, textarea, select'))
      // the token is typed into Connect by this test itself
      .filter((field) => field.id !== 'dc-bearer-token')
      .map((field) => (field as HTMLInputElement).value)
      .join('\n'),
    href: window.location.href,
    cookie: document.cookie,
    localStorage: JSON.stringify(Object.entries(window.localStorage)),
    sessionStorage: JSON.stringify(Object.entries(window.sessionStorage)),
  }))
  for (const [where, text] of Object.entries(snapshot)) {
    scanString(text, `${screen}:${where}`, secrets, findings)
  }
  // the text of a specification is never kept in the browser
  expect(snapshot.localStorage, `specification text in localStorage on ${screen}`).not.toContain('specification ')
  expect(snapshot.sessionStorage, `specification text in sessionStorage on ${screen}`).not.toContain('specification ')
}

test.describe('Secrets after a run with a login', () => {
  let stored: string | undefined

  // here, not in the test: a test that ran out of time can no longer send a request
  test.afterEach(async ({ request }) => {
    if (stored) await deleteStored(request, stored)
  })

  test('no screen, storage, cookie, URL, console line or body shows the client secret, the access token or the bearer token', async ({
    page,
    request,
  }) => {
    test.setTimeout(STORAGE_WAIT_MS + 120_000)

    const clientSecret = readAcmeClientSecret()
    const secrets: Secret[] = [
      { label: 'acme-client-secret', value: clientSecret },
      { label: 'acme-access-token', value: ACME_ACCESS_TOKEN },
      { label: 'bearer-token', value: readBearerToken() },
      { label: 'acme-basic-auth', value: Buffer.from(`dc-collector:${clientSecret}`, 'utf8').toString('base64') },
    ]
    const expectedOrigin = new URL(UI_BASE_URL).origin
    const oauth = acmeCopy('acme-orders-oauth')
    stored = oauth.name
    const findings: LeakFinding[] = []
    const badAuthOrigins: string[] = []
    const bodyScans: Promise<void>[] = []
    let bodiesScanned = 0

    page.on('console', (msg) => scanString(msg.text(), `console.${msg.type()}`, secrets, findings))

    page.on('request', (req) => {
      const url = new URL(req.url())
      scanString(req.url(), `request.url(${req.method()})`, secrets, findings)
      for (const [name, value] of Object.entries(req.headers())) {
        if (name.toLowerCase() === 'authorization') {
          // the bearer token may go in this header, to the UI's own origin, and nothing else may
          if (url.origin !== expectedOrigin) badAuthOrigins.push(`${req.method()} ${req.url()}`)
          scanString(
            value,
            `request.header.authorization(${req.url()})`,
            secrets.filter((secret) => secret.label !== 'bearer-token'),
            findings,
          )
        } else {
          scanString(value, `request.header.${name}(${req.url()})`, secrets, findings)
        }
      }
      scanString(req.postData() ?? '', `request.body(${req.method()} ${req.url()})`, secrets, findings)
    })

    page.on('response', (res) => {
      scanString(res.url(), `response.url(${res.status()})`, secrets, findings)
      for (const [name, value] of Object.entries(res.headers())) {
        scanString(value, `response.header.${name}(${res.url()})`, secrets, findings)
      }
      // every body, a topic's content too, which is a download type
      bodyScans.push(
        res
          .body()
          .then((body) => {
            bodiesScanned++
            scanString(body.toString('utf8'), `response.body(${res.status()} ${res.url()})`, secrets, findings)
          })
          .catch(() => {
            // a redirect has no body
          }),
      )
    })

    const scan = (screen: string) => scanPageSurface(page, screen, secrets, findings)

    // a block a run of acme-reports left would fail this one
    await request.delete('/limits/api.example.com', { headers: authHeaders() })

    // without "Remember token for this tab", so the token must not be in sessionStorage either
    await connectThroughUi(page)
    await scan('Author home')

    await openFile(page, oauth.name, oauth.text)
    await scan('Workbench, Problems')

    await evidenceTab(page, 'Sample')
    const probed = page.waitForResponse((res) => res.url().includes('/specifications/probe'))
    await page.getByRole('button', { name: 'Fetch one response' }).click()
    expect((await probed).status()).toBe(200)
    // the function has the login, so this answer was fetched with the access token
    await expect(page.getByRole('tabpanel').getByText('list of 4')).toBeVisible()
    await scan('Workbench, Sample')

    await evidenceTab(page, 'Dry run')
    await page.getByRole('button', { name: 'Run dry run' }).click()
    await expect(page.getByLabel('Dry run result')).toBeVisible()
    await scan('Workbench, Dry run')

    await page.getByRole('button', { name: 'Save', exact: true }).click()
    const dialog = page.getByRole('dialog', { name: 'Save on the server' })
    await dialog.getByLabel('Name').fill(oauth.name)
    await dialog.getByRole('button', { name: 'Save' }).click()
    await expect(dialog).toBeHidden()

    await evidenceTab(page, 'Run')
    await page.getByRole('button', { name: 'Start task' }).click()
    await expect(page.getByRole('tabpanel').getByRole('status').filter({ hasText: /Started/ })).toBeVisible()
    await scan('Workbench, Run')
    await expect
      .poll(async () => (await workerOf(request, oauth.specificationId))?.status, { timeout: 30_000 })
      .toBe('COMPLETED')
    await waitForEntries(request, oauth.topic)

    await navigate(page, 'Author')
    await page.getByRole('button', { name: /^From an API document/ }).click()
    await expect(page.getByRole('heading', { name: 'Draft from an API document' })).toBeVisible()
    await scan('Draft')

    await navigate(page, 'Specifications')
    await scan('Specifications')
    await page
      .getByRole('navigation', { name: 'Stored specifications' })
      .getByRole('link', { name: oauth.name })
      .click()
    await expect(page.getByRole('button', { name: 'Open in the workbench' })).toBeVisible()
    await expectEditor(page)
    await scan('A stored specification')

    await navigate(page, 'Content')
    await scan('Content')
    await page.getByRole('navigation', { name: 'Topics' }).getByRole('link', { name: oauth.topic }).click()
    const contents = page.getByRole('tablist', { name: 'Contents' })
    await expect(contents).toBeVisible()
    await expect(page.getByRole('group', { name: 'Show as' })).toBeVisible()
    await scan('A topic, an entry')
    for (const tab of await contents.getByRole('tab').all()) {
      const key = await tab.innerText()
      await tab.click()
      await expect(page.getByRole('button', { name: 'Download' })).toBeVisible()
      await scan(`A topic, content ${key}`)
    }
    await page.getByRole('navigation', { name: 'Stream' }).getByRole('link', { name: 'Run records' }).click()
    await expect(page.locator('ol.stream-rail li').first()).toBeVisible()
    await scan('A topic, run records')

    await navigate(page, 'Tasks')
    await expect(page.getByRole('link', { name: oauth.specificationId })).toBeVisible()
    await scan('Tasks')
    await page.getByRole('link', { name: oauth.specificationId }).click()
    await expect(page.getByRole('heading', { name: oauth.specificationId, level: 1 })).toBeVisible()
    await scan('A task')

    await navigate(page, 'Hosts')
    await expect(page.getByText('login.example.com').first()).toBeVisible()
    await scan('Hosts')

    await navigate(page, 'Server')
    await expect(page.getByTestId('host-state-store-card')).toBeVisible()
    await expect(page.getByRole('tab', { name: 'Configuration' })).toHaveAttribute('aria-selected', 'true')
    await expect(page.getByText('every value masked')).toBeVisible()
    await scan('Server, configuration')
    await page.getByRole('tab', { name: 'Contexts' }).click()
    await expect(page.getByText(/registered controller context/)).toBeVisible()
    await scan('Server, contexts')
    await page.getByRole('tab', { name: 'Runtime' }).click()
    await expect(page.getByText('Available processors')).toBeVisible()
    await scan('Server, runtime')
    await page.getByRole('tab', { name: 'Threads' }).click()
    await expect(page.getByText(/groups ·/)).toBeVisible()
    await scan('Server, threads')

    await page.getByRole('link', { name: 'Topic maintenance' }).click()
    await expect(page.getByRole('heading', { name: 'Topic maintenance' })).toBeVisible()
    await scan('Topic maintenance, integrity')
    await page.getByRole('tab', { name: 'Recovery' }).click()
    await scan('Topic maintenance, recovery')

    await Promise.all(bodyScans)

    expect(bodiesScanned).toBeGreaterThan(20)
    expect(badAuthOrigins, 'Authorization header sent to another origin').toEqual([])
    expect(findings, 'secrets in the DOM, storage, cookies, URLs, console or network').toEqual([])
  })
})
