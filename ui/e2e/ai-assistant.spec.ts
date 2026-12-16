import AxeBuilder from '@axe-core/playwright'
import { expect, test } from '@playwright/test'

/**
 * E2E verification for the opt-in AI Assistant Co-Pilot drawer:
 * - Same-origin /ai/* routing with zero external requests
 * - Streaming thinking, tool verification trace, verified spec proposal & operator checklist
 * - Diff preview & undo-safe Apply to Editor
 * - WCAG 2.2 AA (axe) in both light and dark themes
 * - Zero horizontal overflow at 390px mobile viewport
 * - Zero chat/spec/secret persistence in localStorage or sessionStorage
 */

const TEST_TOKEN = 'e2e-test-bearer-token-32-bytes-minimum-length'

const MOCK_AI_HEALTH = {
  status: 'UP',
  configured: true,
  providers: [
    { id: 'anthropic', kind: 'anthropic', authMode: 'api_key', defaultModel: 'claude-sonnet-4-6' },
    { id: 'openai', kind: 'openai', authMode: 'api_key', defaultModel: 'gpt-6.2-sol' },
  ],
  models: [
    {
      id: 'claude-sonnet-4-6',
      displayName: 'Claude Sonnet 4.6',
      providerId: 'anthropic',
      providerKind: 'anthropic',
      role: 'Anthropic coding workhorse',
      contextWindow: 200000,
      maxOutput: 64000,
      supportedReasoning: ['none', 'low', 'medium', 'high'],
      defaultReasoning: 'low',
      promptCaching: true,
    },
    {
      id: 'gpt-6.2-sol',
      displayName: 'GPT-6.2 Sol',
      providerId: 'openai',
      providerKind: 'openai',
      role: 'OpenAI coding workhorse',
      contextWindow: 1050000,
      maxOutput: 128000,
      supportedReasoning: ['low', 'medium', 'high'],
      defaultReasoning: 'low',
      promptCaching: true,
    },
  ],
  defaultModel: 'claude-sonnet-4-6',
  defaultReasoning: 'low',
  skills: ['composing', 'operate', 'run', 'specify', 'start'],
  uiBridge: true,
  dcCapabilities: { draft: false, format: false, probe: false },
}

const PROPOSED_SPEC = `specification AcmeOrders "Collect Acme orders" {
  uses api 1, jq 1
  topic "acme-orders"

  source "https://api.example.com" {
    header accept = "application/json"
    header x-api-key = secret 'acme-api-key'
  }

  feed orders "/orders?page=\${page}" {
    start page = 1
    items jq '.orders[]' key jq '.id' {
      store order
    }
    next page = jq '.nextPage'
  }
}`

function sseFrame(event: string, data: unknown): string {
  return `event: ${event}\ndata: ${JSON.stringify(data)}\n\n`
}

test.describe('AI Assistant Co-Pilot drawer (mocked /ai/* sidecar)', () => {
  test.beforeEach(async ({ page }) => {
    await page.route('**/ui/dev-auth.json', async (route) => {
      await route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ enabled: false }),
      })
    })
    await page.route('**/health**', async (route) => {
      await route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ status: 'UP', 'worker-history': [] }),
      })
    })
    await page.route('**/tasks', async (route) => {
      await route.fulfill({ status: 200, contentType: 'application/json', body: '[]' })
    })
    await page.route('**/limits', async (route) => {
      await route.fulfill({ status: 200, contentType: 'application/json', body: '{"hosts":[]}' })
    })
    await page.route('**/specifications/validate**', async (route) => {
      await route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ valid: true, diagnostics: [] }),
      })
    })
    await page.route('**/ai/health', async (route) => {
      await route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify(MOCK_AI_HEALTH),
      })
    })
    await page.route('**/ai/chat', async (route) => {
      const sseBody = [
        sseFrame('meta', {
          callId: 'call-1',
          providerId: 'anthropic',
          providerKind: 'anthropic',
          model: 'claude-sonnet-4-6',
          reasoning: 'low',
          promptCaching: true,
        }),
        sseFrame('thinking_delta', { text: 'Checking feed grammar and secret bindings.' }),
        sseFrame('tool_start', { id: 't1', name: 'validate_spec' }),
        sseFrame('tool_end', {
          id: 't1',
          name: 'validate_spec',
          ok: true,
          durationMs: 14,
          summary: 'Validated spec (0 errors)',
        }),
        sseFrame('proposal', {
          kind: 'spec_edit',
          payload: {
            specification: PROPOSED_SPEC,
            title: 'AcmeOrders specification',
            summary: 'Collects paged Acme orders with secret header.',
            valid: true,
            errorCount: 0,
            warningCount: 0,
            diagnostics: [],
            operatorRequirements: [
              {
                kind: 'secret-origins',
                name: 'acme-api-key',
                propertyKey: 'data.collector.credentials.acme-api-key.origins',
                suggestedValue: 'https://api.example.com',
                configured: false,
              },
            ],
            notes: ['Run with limit=10 first.'],
          },
        }),
        sseFrame('text_delta', { text: 'Your **AcmeOrders** specification is validated and ready to apply.' }),
        sseFrame('usage', { inputTokens: 1200, outputTokens: 110, cachedTokens: 900, rounds: 2 }),
        sseFrame('done', { finishReason: 'end_turn' }),
      ].join('')

      await route.fulfill({
        status: 200,
        contentType: 'text/event-stream; charset=utf-8',
        body: sseBody,
      })
    })

    await page.goto('/ui/connect')
    await page.getByLabel(/Bearer token/i).fill(TEST_TOKEN)
    await page.getByRole('button', { name: /Connect/i }).click()
    await expect(page.getByRole('heading', { name: /Overview/i })).toBeVisible()
  })

  test('streams verified proposal, applies to editor, passes axe WCAG 2.2 AA in light/dark, and leaks nothing to storage', async ({
    page,
  }) => {
    const externalRequests: string[] = []
    const pageOrigin = new URL(page.url()).origin
    page.on('request', (req) => {
      const origin = new URL(req.url()).origin
      if (origin !== pageOrigin) externalRequests.push(req.url())
    })

    await page.getByRole('link', { name: /^Editor$/i }).click()
    await expect(page.getByRole('heading', { name: /Specification editor/i })).toBeVisible()

    // Open AI Assistant drawer
    await page.getByRole('button', { name: /Open dc AI Assistant/i }).click()
    await expect(page.getByText('dc AI Assistant')).toBeVisible()

    // Send a prompt and verify streaming trace + verified proposal card
    await page.getByLabel('Message dc AI Assistant').fill('Create an AcmeOrders spec')
    await page.getByRole('button', { name: 'Send message' }).click()

    await expect(page.getByText('Validated spec (0 errors)')).toBeVisible()
    await expect(page.getByText('Valid · 0 errors')).toBeVisible()
    await expect(page.getByText('data.collector.credentials.acme-api-key.origins=https://api.example.com')).toBeVisible()
    await expect(page.getByText('cached 900')).toBeVisible()

    // Light theme WCAG 2.2 AA check with drawer open
    const lightAxe = await new AxeBuilder({ page })
      .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'])
      .analyze()
    expect(lightAxe.violations).toEqual([])

    // Dark theme WCAG 2.2 AA check with drawer open (suppressing CSS transition lag like themeManager)
    await page.evaluate(() => {
      document.documentElement.classList.add('theme-switching', 'dark')
      void document.documentElement.offsetHeight
      document.documentElement.classList.remove('theme-switching')
    })
    const darkAxe = await new AxeBuilder({ page })
      .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'])
      .analyze()
    expect(darkAxe.violations).toEqual([])
    await page.evaluate(() => {
      document.documentElement.classList.add('theme-switching')
      document.documentElement.classList.remove('dark')
      void document.documentElement.offsetHeight
      document.documentElement.classList.remove('theme-switching')
    })

    // Preview Diff modal
    await page.getByRole('button', { name: /Preview diff/i }).click()
    const diffDialog = page.getByRole('dialog', { name: 'AcmeOrders specification' })
    await expect(diffDialog).toBeVisible()
    await diffDialog.getByRole('button', { name: /Apply to editor/i }).click()

    // Verify zero storage persistence of spec or chat text (FR-47)
    const storageDump = await page.evaluate(() => ({
      local: JSON.stringify(window.localStorage),
      session: JSON.stringify(window.sessionStorage),
    }))
    expect(storageDump.local).not.toContain('AcmeOrders')
    expect(storageDump.local).not.toContain(TEST_TOKEN)
    expect(storageDump.session).not.toContain('AcmeOrders')
    expect(externalRequests).toEqual([])
  })

  test('fits 390px mobile viewport with zero sideways scroll when drawer is open', async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 })
    await page.getByRole('button', { name: /Open dc AI Assistant/i }).click()
    await expect(page.getByText('dc AI Assistant')).toBeVisible()

    const scrollWidth = await page.evaluate(() => document.documentElement.scrollWidth)
    expect(scrollWidth).toBeLessThanOrEqual(390)
  })

  test('executes live ui_tool_call from SSE to load an Acme example into Editor and posts /ai/tool-result', async ({
    page,
  }) => {
    const toolResults: Array<Record<string, unknown>> = []
    await page.route('**/ai/tool-result', async (route) => {
      const payload = route.request().postDataJSON() as Record<string, unknown>
      toolResults.push(payload)
      await route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ accepted: true }),
      })
    })
    await page.route('**/ai/chat', async (route) => {
      const sseBody = [
        sseFrame('meta', {
          callId: 'call-ui-1',
          providerId: 'anthropic',
          providerKind: 'anthropic',
          model: 'claude-sonnet-4-6',
          reasoning: 'low',
          promptCaching: true,
        }),
        sseFrame('tool_start', { id: 'tui1', name: 'ui_load_example' }),
        sseFrame('ui_tool_call', {
          callId: 'call-ui-1',
          requestId: 'req-ui-1',
          toolUseId: 'tui1',
          name: 'ui_load_example',
          input: { name: 'acme-orders' },
        }),
        sseFrame('tool_end', {
          id: 'tui1',
          name: 'ui_load_example',
          ok: true,
          durationMs: 22,
          summary: 'Loaded acme-orders.dc into Editor',
        }),
        sseFrame('text_delta', { text: 'Loaded **acme-orders.dc** directly into the Specification editor.' }),
        sseFrame('done', { finishReason: 'end_turn' }),
      ].join('')
      await route.fulfill({
        status: 200,
        contentType: 'text/event-stream; charset=utf-8',
        body: sseBody,
      })
    })

    // Start on Overview — ui_load_example must navigate to /editor and load AcmeOrders automatically!
    await page.getByRole('button', { name: /Open dc AI Assistant/i }).click()
    await expect(page.getByText('DCL skill')).toBeVisible()
    await page.getByLabel('Message dc AI Assistant').fill('Load acme-orders')
    await page.getByRole('button', { name: 'Send message' }).click()

    await expect(page.getByRole('heading', { name: /Specification editor/i })).toBeVisible()
    await expect(page.getByText('AcmeOrders', { exact: true })).toBeVisible()
    await expect.poll(() => toolResults.length).toBe(1)
    expect(toolResults[0]?.['ok']).toBe(true)
    expect(toolResults[0]?.['requestId']).toBe('req-ui-1')
  })
})
