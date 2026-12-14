import AxeBuilder from '@axe-core/playwright'
import { expect, test, type Page } from '@playwright/test'
import { connectThroughUi, readBearerToken } from './fixtures/stack'

const WCAG_TAGS = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa']

interface ScreenDef {
  name: string
  navLabel: string
  heading: string
  waitForExtra?: (page: Page) => Promise<void>
}

const AUTH_SCREENS: ScreenDef[] = [
  {
    name: 'Overview',
    navLabel: 'Overview',
    heading: 'Overview',
    waitForExtra: async (page) => {
      await expect(page.getByText('Server UP')).toBeVisible()
    },
  },
  {
    name: 'Tasks',
    navLabel: 'Tasks',
    heading: 'Tasks',
  },
  {
    name: 'Editor',
    navLabel: 'Editor',
    heading: 'Specification editor',
    waitForExtra: async (page) => {
      await expect(page.getByTestId('monaco-spec-editor').locator('.monaco-editor')).toBeVisible({
        timeout: 20_000,
      })
    },
  },
  {
    name: 'Draft',
    navLabel: 'Draft',
    heading: 'Draft specification',
  },
  {
    name: 'Language',
    navLabel: 'Language',
    heading: 'Language reference',
    waitForExtra: async (page) => {
      await expect(page.getByRole('list', { name: 'Language features' })).toBeVisible({ timeout: 10_000 })
    },
  },
  {
    name: 'Hosts',
    navLabel: 'Hosts',
    heading: 'Hosts',
  },
  {
    name: 'Metrics',
    navLabel: 'Metrics',
    heading: 'Metrics',
  },
  {
    name: 'Topics',
    navLabel: 'Topics',
    heading: 'Topics',
  },
  {
    name: 'Server',
    navLabel: 'Server',
    heading: 'Server',
    waitForExtra: async (page) => {
      await expect(page.getByTestId('host-state-store-card')).toBeVisible({ timeout: 10_000 })
    },
  },
  {
    name: 'Demo',
    navLabel: 'Acme demo',
    heading: 'Acme guided demo',
    waitForExtra: async (page) => {
      await expect(page.getByRole('list', { name: 'Acme demo steps' })).toBeVisible({ timeout: 10_000 })
    },
  },
]

async function assertZeroAxeViolations(page: Page, contextLabel: string): Promise<void> {
  // Let finite CSS color transitions settle (ignoring infinite animations like spinners or blinking cursors).
  await page.evaluate(() => {
    const finite = document
      .getAnimations()
      .filter((anim) => anim.effect?.getComputedTiming().iterations !== Infinity)
    return Promise.race([
      Promise.all(finite.map((anim) => anim.finished.catch(() => undefined))),
      new Promise((resolve) => setTimeout(resolve, 400)),
    ])
  })
  const results = await new AxeBuilder({ page }).withTags(WCAG_TAGS).analyze()
  const summary = results.violations.map((v) => ({
    id: v.id,
    impact: v.impact,
    description: v.description,
    nodes: v.nodes.slice(0, 3).map((n) => ({
      target: n.target,
      html: n.html.slice(0, 180),
      failureSummary: n.failureSummary,
    })),
  }))
  expect(summary, `WCAG 2.2 AA violations on ${contextLabel}`).toEqual([])
}

test.describe('Accessibility (WCAG 2.2 AA light & dark), 390px responsive & keyboard-only flow', () => {
  test('FR-41 & FR-42: zero axe WCAG 2.2 AA violations on every screen in both light and dark themes', async ({
    page,
  }) => {
    test.setTimeout(120_000)

    // 1. Connect screen in light and dark
    await page.emulateMedia({ colorScheme: 'light' })
    await page.goto('/ui/connect')
    await expect(page.getByRole('heading', { name: 'Connect to dc' })).toBeVisible()
    await assertZeroAxeViolations(page, 'Connect (light)')

    await page.getByRole('button', { name: /switch to dark theme/i }).click()
    await expect(page.locator('html')).toHaveClass(/dark/)
    await assertZeroAxeViolations(page, 'Connect (dark)')

    // Switch back to light before auditing all authenticated screens in light theme
    await page.getByRole('button', { name: /switch to light theme/i }).click()
    await expect(page.locator('html')).not.toHaveClass(/dark/)

    await connectThroughUi(page)

    // 2. Audit every authenticated screen in LIGHT theme
    for (const screen of AUTH_SCREENS) {
      await page.getByRole('link', { name: screen.navLabel, exact: true }).click()
      await expect(page.getByRole('heading', { name: screen.heading, level: 1 })).toBeVisible({
        timeout: 15_000,
      })
      if (screen.waitForExtra) {
        await screen.waitForExtra(page)
      }
      await assertZeroAxeViolations(page, `${screen.name} (light)`)
    }

    // 3. Switch to DARK theme and audit every authenticated screen
    await page.getByRole('button', { name: /switch to dark theme/i }).click()
    await expect(page.locator('html')).toHaveClass(/dark/)

    for (const screen of AUTH_SCREENS) {
      await page.getByRole('link', { name: screen.navLabel, exact: true }).click()
      await expect(page.getByRole('heading', { name: screen.heading, level: 1 })).toBeVisible({
        timeout: 15_000,
      })
      if (screen.waitForExtra) {
        await screen.waitForExtra(page)
      }
      await assertZeroAxeViolations(page, `${screen.name} (dark)`)
    }
  })

  test('FR-43: 390px mobile viewport has zero horizontal page overflow on every screen', async ({ page }) => {
    test.setTimeout(90_000)

    await page.setViewportSize({ width: 390, height: 844 })
    await page.goto('/ui/connect')
    await expect(page.getByRole('heading', { name: 'Connect to dc' })).toBeVisible()

    const connectScrollWidth = await page.evaluate(() => document.documentElement.scrollWidth)
    expect(connectScrollWidth, 'Connect overflow at 390px').toBeLessThanOrEqual(390)

    await connectThroughUi(page)

    for (const screen of AUTH_SCREENS) {
      if (screen.name !== 'Overview') {
        await page.getByRole('button', { name: 'Open navigation menu' }).click()
        const drawer = page.getByRole('dialog')
        await expect(drawer).toBeVisible()
        await drawer.getByRole('link', { name: screen.navLabel, exact: true }).click()
        await expect(drawer).toBeHidden()
      }

      await expect(page.getByRole('heading', { name: screen.heading, level: 1 })).toBeVisible({
        timeout: 15_000,
      })
      if (screen.waitForExtra) {
        await screen.waitForExtra(page)
      }

      const scrollWidth = await page.evaluate(() => document.documentElement.scrollWidth)
      expect(scrollWidth, `${screen.name} horizontal overflow at 390px (scrollWidth=${scrollWidth})`).toBeLessThanOrEqual(
        390,
      )
    }
  })

  test('FR-41 & FR-48: keyboard-only Connect, navigation, and confirmation dialog focus trap & return', async ({
    page,
  }) => {
    const token = readBearerToken()

    await page.goto('/ui/connect')
    await expect(page.getByRole('heading', { name: 'Connect to dc' })).toBeVisible()

    // Tab until the Bearer token field has focus, type token, press Enter to submit
    let focusedToken = false
    for (let i = 0; i < 12; i++) {
      await page.keyboard.press('Tab')
      const activeId = await page.evaluate(() => document.activeElement?.id ?? '')
      if (activeId === 'dc-bearer-token') {
        focusedToken = true
        break
      }
    }
    expect(focusedToken, 'Should reach Bearer token input via Tab').toBe(true)

    await page.keyboard.type(token)
    await page.keyboard.press('Enter')
    await expect(page.getByRole('heading', { name: 'Overview', level: 1 })).toBeVisible({ timeout: 15_000 })

    // Navigate to Topics using keyboard only
    let reachedTopicsLink = false
    for (let i = 0; i < 20; i++) {
      await page.keyboard.press('Tab')
      const activeText = await page.evaluate(() => document.activeElement?.textContent?.trim() ?? '')
      if (activeText === 'Topics') {
        reachedTopicsLink = true
        await page.keyboard.press('Enter')
        break
      }
    }
    expect(reachedTopicsLink, 'Should reach Topics navigation link via Tab').toBe(true)
    await expect(page.getByRole('heading', { name: 'Topics', level: 1 })).toBeVisible()

    // Tab to the topic name input, enter a topic, Tab to Check, press Enter to open confirmation dialog
    let reachedTopicInput = false
    for (let i = 0; i < 25; i++) {
      await page.keyboard.press('Tab')
      const activeId = await page.evaluate(() => document.activeElement?.id ?? '')
      if (activeId === 'integrity-topic-input') {
        reachedTopicInput = true
        break
      }
    }
    expect(reachedTopicInput, 'Should reach integrity topic input via Tab').toBe(true)

    await page.keyboard.type('acme-orders')
    await page.keyboard.press('Tab')
    const checkBtnText = await page.evaluate(() => document.activeElement?.textContent?.trim() ?? '')
    expect(checkBtnText).toBe('Check')
    await page.keyboard.press('Enter')

    // Confirmation dialog opens and traps focus inside alertdialog
    const dialog = page.getByRole('alertdialog')
    await expect(dialog).toBeVisible()
    await expect(dialog).toContainText('acme-orders')

    for (let i = 0; i < 5; i++) {
      const insideDialog = await page.evaluate(() => {
        const dlg = document.querySelector('[role="alertdialog"]')
        return Boolean(dlg && document.activeElement && dlg.contains(document.activeElement))
      })
      expect(insideDialog, `Focus should remain trapped inside alertdialog on Tab step ${i}`).toBe(true)
      await page.keyboard.press('Tab')
    }

    // Cancel via Escape -> dialog closes and focus returns outside dialog to the trigger button
    await page.keyboard.press('Escape')
    await expect(dialog).toBeHidden()
    await expect(page.getByRole('button', { name: 'Check', exact: true })).toBeFocused()
  })
})
