import { existsSync, readFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import AxeBuilder from '@axe-core/playwright'
import { expect, type APIRequestContext, type Page } from '@playwright/test'

const HERE = dirname(fileURLToPath(import.meta.url))
export const REPO_ROOT = join(HERE, '..', '..', '..')
export const UI_BASE_URL = process.env.DC_UI_URL || 'http://127.0.0.1:9995'
export const DC_DIRECT_URL = process.env.DC_DIRECT_URL || 'http://127.0.0.1:9990'

export const HOME_HEADING = 'How does the source provide its data?'

/** How long an entry of a topic may take to be readable: the storage closes a file each minute. */
export const STORAGE_WAIT_MS = 150_000

export function readBearerToken(): string {
  const tokenPath = join(REPO_ROOT, 'data-collector-server', 'local', 'secrets', 'bearer-token')
  if (!existsSync(tokenPath)) {
    throw new Error(`Bearer token file not found at ${tokenPath}. Start the stack with "just up acme ui" first.`)
  }
  return readFileSync(tokenPath, 'utf8').trim()
}

export function readAcmeClientSecret(): string {
  const secretPath = join(REPO_ROOT, 'examples', 'compose', 'acme', 'acme-client-secret')
  if (!existsSync(secretPath)) {
    throw new Error(`Acme client secret file not found at ${secretPath}.`)
  }
  return readFileSync(secretPath, 'utf8').trim()
}

export function authHeaders(): Record<string, string> {
  return { Authorization: `Bearer ${readBearerToken()}` }
}

export async function connectThroughUi(page: Page, options?: { rememberInTab?: boolean }): Promise<void> {
  await page.goto('/ui/connect')
  await page.getByLabel('Bearer token').fill(readBearerToken())
  if (options?.rememberInTab) {
    await page.getByLabel('Remember token for this tab').check()
  }
  await page.getByRole('button', { name: 'Connect' }).click()
  await page.getByRole('heading', { name: HOME_HEADING }).waitFor({ state: 'visible' })
}

/** Follows a link of the rail, without reloading the page, so that the token and the open text stay. */
export async function navigate(page: Page, label: string): Promise<void> {
  await page
    .getByRole('navigation', { name: 'Main navigation' })
    .getByRole('link', { name: label, exact: true })
    .click()
}

/** Opens a text in the workbench the way an operator opens a .dc file, from the Author home. */
export async function openFile(page: Page, name: string, text: string): Promise<void> {
  await navigate(page, 'Author')
  await page.getByLabel('Open a .dc file').setInputFiles({
    name: `${name}.dc`,
    mimeType: 'text/plain',
    buffer: Buffer.from(text, 'utf8'),
  })
  await expect(page.getByRole('tablist', { name: 'Evidence' })).toBeVisible()
  await expectEditor(page)
}

export async function openExample(page: Page, title: string): Promise<void> {
  await navigate(page, 'Author')
  // the button says the example's mode before its title, and one title may start another
  await page.getByRole('button', { name: new RegExp(`${title}$`) }).click()
  await expect(page.getByRole('tablist', { name: 'Evidence' })).toBeVisible()
  await expectEditor(page)
}

export async function expectEditor(page: Page): Promise<void> {
  await expect(page.getByTestId('monaco-spec-editor').locator('.monaco-editor')).toBeVisible({ timeout: 20_000 })
}

export async function evidenceTab(page: Page, label: 'Problems' | 'Sample' | 'Dry run' | 'Run'): Promise<void> {
  const tab = page.getByRole('tablist', { name: 'Evidence' }).getByRole('tab', { name: new RegExp(`^${label}`) })
  await tab.click()
  await expect(tab).toHaveAttribute('aria-selected', 'true')
}

/** A suffix that no earlier run of the suite has used. */
export function unique(): string {
  return `${Date.now().toString(36)}${Math.floor(Math.random() * 1296).toString(36)}`
}

export interface AcmeCopy {
  /** The name to store the text under. */
  name: string
  specificationId: string
  topic: string
  text: string
}

/** A copy of an Acme specification with an id and a topic of its own, so that no earlier run is in its way. */
export function acmeCopy(file: string): AcmeCopy {
  const suffix = unique()
  const source = readFileSync(join(REPO_ROOT, 'examples', 'compose', 'acme', `${file}.dc`), 'utf8')
  const id = /specification\s+(\w+)/.exec(source)?.[1]
  const topic = /topic\s+"([^"]+)"/.exec(source)?.[1]
  if (!id || !topic) {
    throw new Error(`${file}.dc has no id or no topic`)
  }
  const specificationId = `${id}${suffix}`
  const ownTopic = `${topic}-${suffix}`
  return {
    name: `e2e-${file}-${suffix}`,
    specificationId,
    topic: ownTopic,
    text: source.replace(`specification ${id}`, `specification ${specificationId}`).replace(`topic "${topic}"`, `topic "${ownTopic}"`),
  }
}

export async function deleteStored(request: APIRequestContext, name: string): Promise<void> {
  const res = await request.delete(`/specifications/${name}`, { headers: authHeaders() })
  expect([204, 404]).toContain(res.status())
}

interface RunningTask {
  'task-id': string
  'specification-id': string
}

interface Worker {
  'worker-id': string
  specificationId: string
  status: string
}

/** A task that has ended, from the history of /health. */
export async function workerOf(request: APIRequestContext, specificationId: string): Promise<Worker | undefined> {
  const res = await request.get('/health', { headers: authHeaders() })
  const health = (await res.json()) as { 'worker-history'?: Worker[] }
  return health['worker-history']?.find((worker) => worker.specificationId === specificationId)
}

/** Stops the running tasks of the specifications named, and waits until they are gone. */
export async function stopTasksOf(request: APIRequestContext, specificationIds: string[]): Promise<void> {
  const headers = authHeaders()
  await expect
    .poll(
      async () => {
        const running = (await (await request.get('/tasks', { headers })).json()) as RunningTask[]
        const mine = running.filter((task) => specificationIds.includes(task['specification-id']))
        for (const task of mine) {
          await request.delete(`/tasks/${task['task-id']}`, { headers })
        }
        return mine.length
      },
      { timeout: 45_000 },
    )
    .toBe(0)
}

export async function waitForEntries(request: APIRequestContext, topic: string): Promise<void> {
  await expect
    .poll(
      async () => {
        const res = await request.get(`/topics/${topic}/messages?limit=1`, { headers: authHeaders() })
        if (!res.ok()) return 0
        return ((await res.json()) as { messages: unknown[] }).messages.length
      },
      { timeout: STORAGE_WAIT_MS, intervals: [1_000, 2_000, 5_000] },
    )
    .toBeGreaterThan(0)
}

export interface SeededRun extends AcmeCopy {
  taskId: string
}

/** A stored specification, an ended task of it and a topic with entries: what the screens have to show. */
export async function seedRun(request: APIRequestContext): Promise<SeededRun> {
  const copy = acmeCopy('acme-orders')
  const headers = { ...authHeaders(), 'Content-Type': 'text/plain; charset=utf-8' }
  const stored = await request.put(`/specifications/${copy.name}`, { headers, data: copy.text })
  expect(stored.status()).toBe(200)
  const started = await request.put('/tasks?limit=3', { headers, data: copy.text })
  expect(started.status()).toBe(201)
  await expect
    .poll(async () => (await workerOf(request, copy.specificationId))?.status, { timeout: 30_000 })
    .toBe('COMPLETED')
  await waitForEntries(request, copy.topic)
  const worker = await workerOf(request, copy.specificationId)
  return { ...copy, taskId: worker!['worker-id'] }
}

export async function expectNoAxeViolations(page: Page, label: string): Promise<void> {
  // Let finite CSS transitions settle; spinners and blinking cursors never do.
  await page.evaluate(() => {
    const finite = document
      .getAnimations()
      .filter((animation) => animation.effect?.getComputedTiming().iterations !== Infinity)
    return Promise.race([
      Promise.all(finite.map((animation) => animation.finished.catch(() => undefined))),
      new Promise((resolve) => setTimeout(resolve, 400)),
    ])
  })
  const results = await new AxeBuilder({ page })
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'])
    .analyze()
  const summary = results.violations.map((violation) => ({
    id: violation.id,
    impact: violation.impact,
    nodes: violation.nodes.slice(0, 3).map((node) => ({
      target: node.target,
      html: node.html.slice(0, 180),
      failureSummary: node.failureSummary,
    })),
  }))
  expect(summary, `WCAG 2.2 AA violations on ${label}`).toEqual([])
}

export async function expectNoSidewaysScroll(page: Page, label: string): Promise<void> {
  const widths = await page.evaluate(() => {
    const main = document.getElementById('main-content')
    return {
      page: document.documentElement.scrollWidth,
      main: main ? main.scrollWidth - main.clientWidth : 0,
    }
  })
  expect(widths.page, `${label}: the page scrolls sideways`).toBeLessThanOrEqual(390)
  // the shell scrolls inside <main>, so the page's own width alone would not tell
  expect(widths.main, `${label}: the content scrolls sideways`).toBeLessThanOrEqual(0)
}
