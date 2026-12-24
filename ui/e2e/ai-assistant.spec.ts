import { expect, test, type Page, type Route } from '@playwright/test'
import {
  connectThroughUi,
  expectEditor,
  expectNoAxeViolations,
  expectNoSidewaysScroll,
  navigate,
  openExample,
  readBearerToken,
} from './fixtures/stack'

/** The AI assistant's drawer. The sidecar is made up here (/ai/*); dc is the real one. */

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
}
`

function sseFrame(event: string, data: unknown): string {
  return `event: ${event}\ndata: ${JSON.stringify(data)}\n\n`
}

const META = sseFrame('meta', {
  callId: 'call-1',
  providerId: 'anthropic',
  providerKind: 'anthropic',
  model: 'claude-sonnet-4-6',
  reasoning: 'low',
  promptCaching: true,
})

function answerChat(frames: string[]) {
  return (route: Route) =>
    route.fulfill({
      status: 200,
      contentType: 'text/event-stream; charset=utf-8',
      body: [META, ...frames, sseFrame('done', { finishReason: 'end_turn' })].join(''),
    })
}

async function send(page: Page, message: string): Promise<void> {
  await page.getByLabel('Message dc AI Assistant').fill(message)
  await page.getByRole('button', { name: 'Send message' }).click()
}

async function openAssistant(page: Page): Promise<void> {
  await page.getByRole('button', { name: 'Assistant', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'dc AI Assistant' })).toBeVisible()
}

test.describe('AI Assistant drawer, with a made-up sidecar', () => {
  test.beforeEach(async ({ page }) => {
    await page.route('**/ui/dev-auth.json', (route) => route.fulfill({ json: { enabled: false } }))
    await page.route('**/ai/health', (route) => route.fulfill({ json: MOCK_AI_HEALTH }))
    await connectThroughUi(page)
  })

  test('a checked proposal streams into the editor, with no axe violation in either theme and nothing in storage', async ({
    page,
  }) => {
    await page.route(
      '**/ai/chat',
      answerChat([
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
            tried: [{ functionName: 'orders', items: 3, next: '2', problem: null }],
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
      ]),
    )
    const externalRequests: string[] = []
    const origin = new URL(page.url()).origin
    page.on('request', (req) => {
      const url = new URL(req.url())
      if (url.protocol.startsWith('http') && url.origin !== origin) externalRequests.push(req.url())
    })

    await page.getByRole('button', { name: 'Start with an empty specification' }).click()
    await expectEditor(page)
    await page.getByRole('button', { name: 'Ask the assistant' }).click()
    await expect(page.getByRole('heading', { name: 'dc AI Assistant' })).toBeVisible()
    await send(page, 'Create an AcmeOrders spec')

    await expect(page.getByText('Validated spec (0 errors)')).toBeVisible()
    await expect(page.getByText('Valid · 0 errors')).toBeVisible()
    await expect(page.getByText('gave 3 entries in the dry run, next page 2')).toBeVisible()
    await expect(page.getByText('data.collector.credentials.acme-api-key.origins=https://api.example.com')).toBeVisible()
    await expect(page.getByText('cached 900')).toBeVisible()

    await expectNoAxeViolations(page, 'assistant open (light)')
    // the rail's theme button is under no overlay at this width
    await page.getByRole('button', { name: 'Dark theme' }).click()
    await expect(page.locator('html')).toHaveClass(/dark/)
    await expectNoAxeViolations(page, 'assistant open (dark)')
    await page.getByRole('button', { name: 'Light theme' }).click()

    await page.getByRole('button', { name: 'Preview diff' }).click()
    const diff = page.getByRole('dialog', { name: 'AcmeOrders specification' })
    await expect(diff).toBeVisible()
    await diff.getByRole('button', { name: 'Apply to editor' }).click()
    await expect(page.getByRole('heading', { name: 'AcmeOrders', level: 1 })).toBeVisible()
    await expect(page.getByTestId('monaco-spec-editor').locator('.view-lines')).toContainText('x-api-key')

    const storage = await page.evaluate(() => ({
      local: JSON.stringify(Object.entries(window.localStorage)),
      session: JSON.stringify(Object.entries(window.sessionStorage)),
    }))
    for (const text of ['AcmeOrders', readBearerToken()]) {
      expect(storage.local).not.toContain(text)
      expect(storage.session).not.toContain(text)
    }
    expect(externalRequests).toEqual([])
  })

  test('at 390px the drawer opens from the menu and nothing scrolls sideways', async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 })
    await page.getByRole('button', { name: 'Open navigation menu' }).click()
    await openAssistant(page)
    // the menu has given way to the drawer
    await expect(page.getByRole('dialog', { name: 'Navigation' })).toBeHidden()
    await page.getByLabel('Message dc AI Assistant').click()
    await expectNoSidewaysScroll(page, 'assistant open')
  })

  test('a live ui_tool_call loads an Acme example into the workbench and posts its result', async ({ page }) => {
    const toolResults: Array<Record<string, unknown>> = []
    await page.route('**/ai/tool-result', async (route) => {
      toolResults.push(route.request().postDataJSON() as Record<string, unknown>)
      await route.fulfill({ json: { accepted: true } })
    })
    await page.route(
      '**/ai/chat',
      answerChat([
        sseFrame('tool_start', { id: 'tui1', name: 'ui_load_example' }),
        sseFrame('ui_tool_call', {
          callId: 'call-1',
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
          summary: 'Loaded acme-orders.dc into the workbench',
        }),
        sseFrame('text_delta', { text: 'Loaded **acme-orders.dc** into the workbench.' }),
      ]),
    )

    // from the Author home, the call has to open the workbench itself
    await openAssistant(page)
    await expect(page.getByText('DCL skill')).toBeVisible()
    await send(page, 'Load acme-orders')

    await expect(page.getByRole('heading', { name: 'AcmeOrders', level: 1 })).toBeVisible()
    await expectEditor(page)
    await expect.poll(() => toolResults.length).toBe(1)
    expect(toolResults[0]?.['ok']).toBe(true)
    expect(toolResults[0]?.['requestId']).toBe('req-ui-1')
  })

  test('a proposed fetch of one answer sends nothing until clicked, and then one request', async ({ page }) => {
    await page.route(
      '**/ai/chat',
      answerChat([
        sseFrame('proposal', {
          kind: 'action',
          payload: {
            action: 'confirm_fetch_sample',
            label: 'Fetch one response of orders',
            reason: 'The entries are chosen in a real answer.',
            target: 'orders',
          },
        }),
      ]),
    )
    const probes: string[] = []
    page.on('request', (req) => {
      if (new URL(req.url()).pathname === '/specifications/probe') probes.push(req.method())
    })

    await navigate(page, 'Author')
    await openExample(page, 'Collect the orders of the Acme API')
    await openAssistant(page)
    await send(page, 'Fetch an answer')

    const button = page.getByRole('button', { name: 'Fetch one response of orders' })
    await expect(button).toBeVisible()
    await expect(page.getByRole('button', { name: 'Send message' })).toBeVisible()
    // long enough for a request sent without a click to show
    await page.waitForTimeout(1_500)
    expect(probes).toEqual([])

    await button.click()
    await expect(page.getByRole('status').filter({ hasText: /^Fetched: 200/ })).toBeVisible()
    await expect(page.getByRole('button', { name: 'Fetched' })).toBeDisabled()
    await page.waitForTimeout(1_000)
    expect(probes).toEqual(['POST'])
  })
})
