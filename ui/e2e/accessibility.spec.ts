import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { expect, test, type Page } from '@playwright/test'
import {
  HOME_HEADING,
  REPO_ROOT,
  STORAGE_WAIT_MS,
  connectThroughUi,
  deleteStored,
  evidenceTab,
  expectEditor,
  expectNoAxeViolations,
  expectNoSidewaysScroll,
  navigate,
  readBearerToken,
  seedRun,
  unique,
  type SeededRun,
} from './fixtures/stack'

let seeded: SeededRun

/** Goes through every screen behind Connect, without a reload, and calls the check on each. */
async function everyScreen(page: Page, follow: (label: string) => Promise<void>, check: (name: string) => Promise<void>) {
  const heading = (name: string) => expect(page.getByRole('heading', { name, level: 1 })).toBeVisible()

  await follow('Author')
  await heading(HOME_HEADING)
  await check('Author home')

  await page.getByRole('button', { name: /Collect the orders of the Acme API$/ }).click()
  await expectEditor(page)
  await expect(page.getByText('No problems found.')).toBeVisible()
  await check('Workbench, Problems')
  await evidenceTab(page, 'Sample')
  await expect(page.getByRole('button', { name: 'Fetch one response' })).toBeVisible()
  await check('Workbench, Sample')
  await evidenceTab(page, 'Dry run')
  await page.getByRole('button', { name: 'Run dry run' }).click()
  await expect(page.getByLabel('Dry run result')).toBeVisible()
  await check('Workbench, Dry run')
  await evidenceTab(page, 'Run')
  await expect(page.getByRole('button', { name: 'Start task' })).toBeVisible()
  await check('Workbench, Run')

  await follow('Author')
  await page.getByRole('button', { name: /^Pages of an API/ }).click()
  await expect(page.getByRole('complementary', { name: 'Steps' })).toBeVisible()
  await expectEditor(page)
  await check('Workbench with steps')

  await follow('Author')
  await page.getByRole('button', { name: /^From an API document/ }).click()
  await heading('Draft from an API document')
  await page.getByLabel('API document').setInputFiles({
    name: 'acme-openapi.yaml',
    mimeType: 'application/yaml',
    buffer: readFileSync(join(REPO_ROOT, 'examples', 'compose', 'acme', 'acme-openapi.yaml')),
  })
  await expect(page.getByRole('button', { name: 'Draft the specification' })).toBeVisible()
  await check('Draft')

  await follow('Specifications')
  await expect(page.getByRole('navigation', { name: 'Stored specifications' })).toBeVisible()
  await check('Specifications')
  await page.getByRole('navigation', { name: 'Stored specifications' }).getByRole('link', { name: seeded.name }).click()
  await expect(page.getByRole('button', { name: 'Open in the workbench' })).toBeVisible()
  await expectEditor(page)
  await check('A stored specification')

  await follow('Content')
  await expect(page.getByRole('navigation', { name: 'Topics' })).toBeVisible()
  await check('Content')
  await page.getByRole('navigation', { name: 'Topics' }).getByRole('link', { name: seeded.topic }).click()
  await expect(page.getByRole('tablist', { name: 'Contents' })).toBeVisible()
  await expect(page.getByRole('group', { name: 'Show as' })).toBeVisible()
  await check('A topic')

  await follow('Tasks')
  await heading('Tasks')
  await expect(page.getByRole('link', { name: seeded.specificationId })).toBeVisible()
  await check('Tasks')
  await page.getByRole('link', { name: seeded.specificationId }).click()
  await heading(seeded.specificationId)
  await check('A task')

  await follow('Hosts')
  await heading('Hosts')
  await expect(page.getByText('api.example.com').first()).toBeVisible()
  await check('Hosts')

  await follow('Server')
  await heading('Server')
  await expect(page.getByTestId('host-state-store-card')).toBeVisible()
  await check('Server')
  await page.getByRole('link', { name: 'Topic maintenance' }).click()
  await heading('Topic maintenance')
  await check('Topic maintenance, integrity')
  await page.getByRole('tab', { name: 'Recovery' }).click()
  await check('Topic maintenance, recovery')
}

test.describe('Accessibility, 390px and the keyboard', () => {
  test.beforeAll(async ({ playwright, baseURL }) => {
    test.setTimeout(STORAGE_WAIT_MS + 60_000)
    const request = await playwright.request.newContext({ baseURL })
    seeded = await seedRun(request)
    await request.dispose()
  })

  test.afterAll(async ({ playwright, baseURL }) => {
    const request = await playwright.request.newContext({ baseURL })
    if (seeded) await deleteStored(request, seeded.name)
    await request.dispose()
  })

  for (const theme of ['light', 'dark'] as const) {
    test(`every screen has no axe WCAG 2.2 AA violations in the ${theme} theme`, async ({ page }) => {
      test.setTimeout(180_000)
      await page.emulateMedia({ colorScheme: theme })
      await page.goto('/ui/connect')
      await expect(page.getByRole('heading', { name: 'Connect to dc' })).toBeVisible()
      await expectNoAxeViolations(page, `Connect (${theme})`)
      await connectThroughUi(page)

      await everyScreen(
        page,
        (label) => navigate(page, label),
        (name) => expectNoAxeViolations(page, `${name} (${theme})`),
      )
    })
  }

  test('no screen scrolls sideways at 390px', async ({ page }) => {
    test.setTimeout(120_000)
    await page.setViewportSize({ width: 390, height: 844 })
    await page.goto('/ui/connect')
    await expect(page.getByRole('heading', { name: 'Connect to dc' })).toBeVisible()
    await expectNoSidewaysScroll(page, 'Connect')
    await connectThroughUi(page)

    const follow = async (label: string) => {
      await page.getByRole('button', { name: 'Open navigation menu' }).click()
      const menu = page.getByRole('dialog')
      await menu.getByRole('link', { name: label, exact: true }).click()
      await expect(menu).toBeHidden()
    }
    await everyScreen(page, follow, (name) => expectNoSidewaysScroll(page, name))
  })

  test('the keyboard alone connects, navigates and leaves a confirmation dialog that keeps and returns the focus', async ({
    page,
  }) => {
    const tabTo = async (what: string, reached: () => Promise<boolean>) => {
      for (let i = 0; i < 40; i++) {
        await page.keyboard.press('Tab')
        if (await reached()) return
      }
      throw new Error(`Tab never reached ${what}`)
    }
    const focusedId = () => page.evaluate(() => document.activeElement?.id ?? '')
    const focusedText = () => page.evaluate(() => document.activeElement?.textContent?.trim() ?? '')

    await page.goto('/ui/connect')
    await expect(page.getByRole('heading', { name: 'Connect to dc' })).toBeVisible()
    await tabTo('the token', async () => (await focusedId()) === 'dc-bearer-token')
    await page.keyboard.type(readBearerToken())
    await page.keyboard.press('Enter')
    await expect(page.getByRole('heading', { name: HOME_HEADING })).toBeVisible()

    await tabTo('Server in the rail', async () => (await focusedText()) === 'Server')
    await page.keyboard.press('Enter')
    await expect(page.getByRole('heading', { name: 'Server', level: 1 })).toBeVisible()
    await expect(page.getByTestId('host-state-store-card')).toBeVisible()

    await tabTo('Topic maintenance', async () => (await focusedText()) === 'Topic maintenance')
    await page.keyboard.press('Enter')
    await expect(page.getByRole('heading', { name: 'Topic maintenance', level: 1 })).toBeVisible()

    await tabTo('the topic name', async () => (await focusedId()) === 'integrity-topic-input')
    const topic = `e2e-keyboard-${unique()}`
    await page.keyboard.type(topic)
    await page.keyboard.press('Tab')
    expect(await focusedText()).toBe('Check')
    await page.keyboard.press('Enter')

    const dialog = page.getByRole('alertdialog')
    await expect(dialog).toBeVisible()
    await expect(dialog).toContainText(topic)
    for (let i = 0; i < 5; i++) {
      const inside = await page.evaluate(() =>
        Boolean(document.querySelector('[role="alertdialog"]')?.contains(document.activeElement)),
      )
      expect(inside, `focus stays in the dialog at Tab ${i}`).toBe(true)
      await page.keyboard.press('Tab')
    }

    await page.keyboard.press('Escape')
    await expect(dialog).toBeHidden()
    await expect(page.getByRole('button', { name: 'Check', exact: true })).toBeFocused()
  })
})
