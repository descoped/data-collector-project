import { describe, expect, it, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'
import { MarkdownView } from './MarkdownView'
import { ProposalCards } from './ProposalCards'
import { tokenStore } from '@/auth/token-store'
import { aiStore } from './ai-store'
import { uiWorkbenchBridge } from './ui-workbench-bridge'
import { sessionStore } from '@/lib/session-store'
import { json, outlineAnswer, PAGED, serve } from '@/test-support'

vi.mock('@tanstack/react-router', () => ({
  useNavigate: () => vi.fn(),
}))

describe('AI Assistant components', () => {
  beforeEach(() => {
    aiStore.resetAll()
    sessionStore.clearAll()
    tokenStore.resetForTests('http://127.0.0.1:9995')
    tokenStore.setCredentials('http://127.0.0.1:9995', 'test-token', false)
  })

  it('renders markdown strictly as plain React nodes without HTML execution (FR-47)', () => {
    const { container } = render(
      <MarkdownView
        content={`## Summary\n\nCheck \`uses api 1\` and **never** execute <script>alert(1)</script> or <img src=x onerror=alert(1)>.\n\n\`\`\`dc\nspecification Test "t" {}\n\`\`\``}
      />,
    )
    expect(container.querySelector('script')).toBeNull()
    expect(container.querySelector('img')).toBeNull()
    expect(screen.getByText(/<script>alert\(1\)<\/script>/)).toBeInTheDocument()
    expect(screen.getByText(/specification Test/)).toBeInTheDocument()
  })

  it('renders verified spec proposal with operator checklist and applies via registered undo-safe handler', () => {
    const appliedSpecs: string[] = []
    aiStore.registerApplyEditHandler((spec) => appliedSpecs.push(spec))

    render(
      <ProposalCards
        proposals={[
          {
            kind: 'spec_edit',
            payload: {
              specification: 'specification Acme "Collect" {\n  uses api 1, jq 1\n  topic "acme"\n}',
              title: 'Acme spec',
              summary: 'Collects Acme items.',
              valid: true,
              errorCount: 0,
              warningCount: 0,
              diagnostics: [],
              operatorRequirements: [
                {
                  kind: 'secret-origins',
                  name: 'acme-key',
                  propertyKey: 'data.collector.credentials.acme-key.origins',
                  suggestedValue: 'https://api.example.com',
                  configured: false,
                },
              ],
              notes: ['Start with limit=10.'],
              tried: [
                { functionName: 'list', items: 3, next: '"c2"', problem: null },
                { functionName: 'login', items: null, next: null, problem: 'A journey has no dry run' },
              ],
            },
          },
        ]}
      />,
    )

    expect(screen.getByText('Valid · 0 errors')).toBeInTheDocument()
    expect(screen.getByText(/gave 3 entries in the dry run, next page "c2"/)).toBeInTheDocument()
    expect(screen.getByText(/not tried: A journey has no dry run/)).toBeInTheDocument()
    expect(screen.getByText('data.collector.credentials.acme-key.origins=https://api.example.com')).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: /Apply to editor/i }))
    expect(appliedSpecs).toHaveLength(1)
    expect(appliedSpecs[0]).toContain('specification Acme')
  })

  it('supports Undo edit on live-applied spec edits and 1-click Start task confirmation', async () => {
    const appliedSpecs: string[] = []
    aiStore.registerApplyEditHandler((spec) => appliedSpecs.push(spec))

    const submitSpy = vi.fn(async () => {})
    const unregisterRouter = uiWorkbenchBridge.registerRouter(
      () => {},
      () => ({ pathname: '/ui/author', search: {} }),
    )
    const unregisterEditor = uiWorkbenchBridge.registerEditor({
      applyEdit: (s) => appliedSpecs.push(s),
      revealPosition: () => {},
      getSelectionInfo: () => ({ line: 1, column: 1, selectedText: '' }),
      setActiveTab: () => {},
      getActiveTab: () => 'start',
      triggerValidate: () => {},
    })
    const unregisterStart = uiWorkbenchBridge.registerStartTask({
      getState: () => ({ limit: '5', readAhead: '', debug: false, previous: '', parameters: {}, outcomeKind: 'idle' }),
      configure: () => {},
      submit: submitSpy,
    })

    try {
      render(
        <ProposalCards
          proposals={[
            {
              kind: 'spec_edit',
              payload: {
                specification: 'specification NewSpec "New" {\n  uses api 1\n}',
                previousSpecification: 'specification OldSpec "Old" {\n  uses api 1\n}',
                applied: true,
                title: 'Updated in Editor',
                summary: 'Applied live.',
                valid: true,
                errorCount: 0,
                warningCount: 0,
                diagnostics: [],
                operatorRequirements: [],
                notes: [],
                tried: [],
              },
            },
            {
              kind: 'action',
              payload: {
                action: 'confirm_start_task',
                label: 'Start task (NewSpec, limit=5)',
                reason: 'Test run with small limit.',
                target: 'NewSpec',
                limit: 5,
              },
            },
          ]}
        />,
      )

      expect(screen.getByText(/Not tried on a response/)).toBeInTheDocument()
      fireEvent.click(screen.getByRole('button', { name: /Undo edit/i }))
      expect(appliedSpecs[0]).toContain('specification OldSpec')

      fireEvent.click(screen.getByRole('button', { name: /Start task \(NewSpec, limit=5\)/i }))
      await vi.waitFor(() => expect(submitSpy).toHaveBeenCalledTimes(1))
    } finally {
      unregisterStart()
      unregisterEditor()
      unregisterRouter()
    }
  })

  it('drives the text, a page trial, the start of a task and navigation via uiWorkbenchBridge', async () => {
    const navigated: Array<{ to: string; search?: Record<string, string | undefined> }> = []
    let activeTab: 'start' | 'dry-run' = 'start'
    const revealed: Array<{ line: number; col: number }> = []
    const dryRunSpy = vi.fn(async () => ({
      ok: true,
      summary: "Dry run 'orders': 2 items",
      result: null,
    }))
    const configureTaskSpy = vi.fn()

    const unregRouter = uiWorkbenchBridge.registerRouter(
      (opts) => {
        navigated.push({ to: opts.to, ...(opts.params ? { params: opts.params } : {}), ...(opts.search ? { search: opts.search } : {}) })
      },
      () => ({ pathname: '/ui/author', search: {} }),
    )
    const unregEditor = uiWorkbenchBridge.registerEditor({
      applyEdit: (s) => sessionStore.setEditorDraft({ text: s }),
      revealPosition: (line, col = 1) => revealed.push({ line, col }),
      getSelectionInfo: () => ({ line: 3, column: 5, selectedText: 'orders' }),
      setActiveTab: (tab) => {
        activeTab = tab
      },
      getActiveTab: () => activeTab,
      triggerValidate: () => {},
    })
    const unregDryRun = uiWorkbenchBridge.registerDryRun({
      getState: () => ({
        selectedFunction: 'orders',
        selectedAnswerId: 'page-1',
        status: '200',
        headers: 'Content-Type: application/json',
        bodyPreview: '{}',
        bodyLength: 2,
        arguments: { page: '1' },
        parameters: {},
        refusalReason: null,
        serverError: null,
        lastResultSummary: null,
      }),
      configureAndRun: dryRunSpy,
    })
    const unregStart = uiWorkbenchBridge.registerStartTask({
      getState: () => ({ limit: '10', readAhead: '', debug: true, previous: '', parameters: {}, outcomeKind: 'idle' }),
      configure: configureTaskSpy,
      submit: async () => {},
    })

    serve({ 'POST /specifications/outline': json(outlineAnswer({ id: 'AcmeOrders', functions: [PAGED] })) })
    try {
      const loadRes = await uiWorkbenchBridge.executeToolCall('ui_load_example', { name: 'acme-orders' })
      expect(loadRes.ok).toBe(true)
      expect(sessionStore.getEditorDraft().text).toContain('specification AcmeOrders')

      const stateRes = await uiWorkbenchBridge.executeToolCall('ui_read_state', {})
      expect(stateRes.ok).toBe(true)
      const stateData = stateRes.data as { route: string; editor: { specificationId: string; selection: { line: number } } }
      expect(stateData.route).toBe('/author')
      expect(stateData.editor.specificationId).toBe('AcmeOrders')
      expect(stateData.editor.selection.line).toBe(3)

      const revealRes = await uiWorkbenchBridge.executeToolCall('ui_reveal_line', { line: 7, column: 2 })
      expect(revealRes.ok).toBe(true)
      expect(revealed).toEqual([{ line: 7, col: 2 }])

      const dryRes = await uiWorkbenchBridge.executeToolCall('ui_dry_run', { function_name: 'orders', run: true })
      expect(dryRes.ok).toBe(true)
      expect(activeTab).toBe('dry-run')
      expect(dryRunSpy).toHaveBeenCalledTimes(1)

      const cfgRes = await uiWorkbenchBridge.executeToolCall('ui_configure_task', { limit: 5, debug: true })
      expect(cfgRes.ok).toBe(true)
      expect(activeTab).toBe('start')
      expect(configureTaskSpy).toHaveBeenCalledWith(expect.objectContaining({ limit: 5, debug: true }))

      const navRes = await uiWorkbenchBridge.executeToolCall('ui_navigate', { route: '/content/$topic', topic: 'acme-orders' })
      expect(navRes.ok).toBe(true)
      expect(navigated[0]).toEqual({ to: '/content/$topic', params: { topic: 'acme-orders' } })

      const noName = await uiWorkbenchBridge.executeToolCall('ui_navigate', { route: '/specifications/$name' })
      expect(noName.ok).toBe(false)
    } finally {
      unregStart()
      unregDryRun()
      unregEditor()
      unregRouter()
    }
  })
})
