import { getStoredSpecification, listStoredSpecifications, putStoredSpecification } from '@/api/endpoints'
import { DcApiError } from '@/api/types'
import type { DryRunResult, TaskSettingsParams } from '@/api/types'
import { ACME_GALLERY } from '@/generated/acme-gallery'
import { sessionStore } from '@/lib/session-store'
import { outlineIfRead } from '@/lib/outline'
import { aiStore } from './ai-store'

/**
 * Strictly in-memory imperative bridge ("arms and hands") allowing the AI Assistant
 * to read the live state of the workbench and drive its text, a page tried against a sample, the start of a task,
 * the specifications the server stores, and navigation.
 *
 * Security invariants:
 * - Never touches browser storage (localStorage, sessionStorage, cookies).
 * - Never executes destructive server operations (Stop task, Clear block, Recover).
 * - Starting a task always goes through explicit 1-click operator confirmation.
 */

export interface EditorSelectionInfo {
  readonly line: number
  readonly column: number
  readonly selectedText: string
}

export interface EditorController {
  applyEdit: (nextSpec: string) => void
  revealPosition: (line: number, column?: number) => void
  getSelectionInfo: () => EditorSelectionInfo | null
  setActiveTab: (tab: 'start' | 'dry-run') => void
  getActiveTab: () => 'start' | 'dry-run'
  triggerValidate: (specText: string) => void
}

export interface DryRunStateSnapshot {
  readonly selectedFunction: string
  readonly selectedAnswerId: string
  readonly status: string
  readonly headers: string
  readonly bodyPreview: string
  readonly bodyLength: number
  readonly arguments: Record<string, string>
  readonly parameters: Record<string, string>
  readonly refusalReason: string | null
  readonly serverError: string | null
  readonly lastResultSummary: string | null
}

export interface DryRunCommandInput {
  readonly functionName?: string
  readonly savedAnswerId?: string
  readonly status?: number
  readonly headers?: Record<string, string>
  readonly body?: string
  readonly arguments?: Record<string, string>
  readonly parameters?: Record<string, string>
  readonly run: boolean
}

export interface DryRunCommandOutcome {
  readonly ok: boolean
  readonly summary: string
  readonly result?: DryRunResult | null
  readonly error?: string | null
}

export interface DryRunController {
  getState: () => DryRunStateSnapshot
  configureAndRun: (input: DryRunCommandInput) => Promise<DryRunCommandOutcome>
}

export interface StartTaskStateSnapshot {
  readonly limit: string
  readonly readAhead: string
  readonly debug: boolean
  readonly previous: string
  readonly parameters: Record<string, string>
  readonly outcomeKind: string
}

export interface StartTaskController {
  getState: () => StartTaskStateSnapshot
  configure: (settings: TaskSettingsParams) => void
  submit: () => Promise<void>
}

export interface UiToolResult {
  readonly ok: boolean
  readonly summary: string
  readonly data?: unknown
}

export type WorkbenchNavigateFn = (opts: {
  to: string
  params?: Record<string, string>
  search?: Record<string, string | undefined>
}) => void | Promise<void>

export interface WorkbenchRouterSnapshot {
  readonly pathname: string
  readonly search: Record<string, unknown>
}

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => window.setTimeout(resolve, ms))
}

function strArg(input: Record<string, unknown>, key: string): string | undefined {
  const val = input[key]
  return typeof val === 'string' && val.trim().length > 0 ? val : undefined
}

function intArg(input: Record<string, unknown>, key: string): number | undefined {
  const val = input[key]
  return typeof val === 'number' && Number.isFinite(val) ? Math.trunc(val) : undefined
}

function parseJsonStringRecord(raw: string | undefined): Record<string, string> | undefined {
  if (!raw) return undefined
  const parsed: unknown = JSON.parse(raw)
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
    throw new Error('Expected a JSON object string')
  }
  const out: Record<string, string> = {}
  for (const [k, v] of Object.entries(parsed as Record<string, unknown>)) {
    if (v !== undefined && v !== null) {
      out[k] = String(v)
    }
  }
  return out
}

class UiWorkbenchBridge {
  private editorCtrl: EditorController | null = null
  private dryRunCtrl: DryRunController | null = null
  private startTaskCtrl: StartTaskController | null = null
  private navigateFn: WorkbenchNavigateFn | null = null
  private getRouteFn: (() => WorkbenchRouterSnapshot) | null = null

  registerRouter(navigate: WorkbenchNavigateFn, getRoute: () => WorkbenchRouterSnapshot): () => void {
    this.navigateFn = navigate
    this.getRouteFn = getRoute
    return () => {
      if (this.navigateFn === navigate) {
        this.navigateFn = null
        this.getRouteFn = null
      }
    }
  }

  registerEditor(ctrl: EditorController): () => void {
    this.editorCtrl = ctrl
    return () => {
      if (this.editorCtrl === ctrl) this.editorCtrl = null
    }
  }

  registerDryRun(ctrl: DryRunController): () => void {
    this.dryRunCtrl = ctrl
    return () => {
      if (this.dryRunCtrl === ctrl) this.dryRunCtrl = null
    }
  }

  registerStartTask(ctrl: StartTaskController): () => void {
    this.startTaskCtrl = ctrl
    return () => {
      if (this.startTaskCtrl === ctrl) this.startTaskCtrl = null
    }
  }

  private async waitFor<T>(getter: () => T | null, timeoutMs = 1_500): Promise<T | null> {
    const first = getter()
    if (first) return first
    const deadline = Date.now() + timeoutMs
    while (Date.now() < deadline) {
      await sleep(30)
      const val = getter()
      if (val) return val
    }
    return getter()
  }

  private async ensureEditorMounted(): Promise<EditorController | null> {
    if (!this.editorCtrl && this.navigateFn) {
      await this.navigateFn({ to: '/author' })
    }
    return this.waitFor(() => this.editorCtrl)
  }

  async submitStartTask(): Promise<boolean> {
    const editor = await this.ensureEditorMounted()
    if (!editor) return false
    editor.setActiveTab('start')
    const startCtrl = await this.waitFor(() => this.startTaskCtrl)
    if (!startCtrl) return false
    await startCtrl.submit()
    return true
  }

  async executeToolCall(name: string, input: Record<string, unknown>): Promise<UiToolResult> {
    try {
      switch (name) {
        case 'ui_read_state': {
          const route = this.getRouteFn?.() ?? { pathname: '/unknown', search: {} }
          const draft = sessionStore.getEditorDraft()
          const parsed = await outlineIfRead(draft.text)
          const aiState = aiStore.getState()
          const selection = this.editorCtrl?.getSelectionInfo() ?? null
          const activeTab = this.editorCtrl?.getActiveTab() ?? null
          const dryRun = this.dryRunCtrl?.getState() ?? null
          const startTask = this.startTaskCtrl?.getState() ?? null

          return {
            ok: true,
            summary: `Read UI state (${route.pathname.replace(/^\/ui/, '') || '/'})`,
            data: {
              route: route.pathname.replace(/^\/ui/, '') || '/',
              search: route.search,
              editor: {
                mounted: Boolean(this.editorCtrl),
                label: draft.label,
                storedAs: draft.stored?.name ?? null,
                saved: !sessionStore.isDirty(),
                specificationId: parsed.specificationId,
                topic: parsed.topic,
                uses: parsed.uses,
                functions: parsed.functions.map((f) => ({ id: f.id, kind: f.kind, params: f.params })),
                parameters: parsed.parameters,
                lineCount: draft.text ? draft.text.split('\n').length : 0,
                text: draft.text.slice(0, 32_000),
                selection,
                activeTab,
                diagnostics: aiState.editorDiagnostics,
                savedAnswers: draft.savedAnswers.map((a) => ({
                  id: a.id,
                  label: a.label,
                  path: a.path,
                  status: a.status,
                  contentType: a.contentType,
                })),
              },
              dryRun,
              startTask,
              acmeGalleryIds: ACME_GALLERY.map((e) => ({ id: e.id, mode: e.mode, title: e.title })),
            },
          }
        }

        case 'ui_navigate': {
          const route = strArg(input, 'route')
          if (!route || !this.navigateFn) {
            return { ok: false, summary: 'Could not navigate UI', data: { error: 'route or router unavailable' } }
          }
          if (route === '/tasks/$taskId') {
            const taskId = strArg(input, 'task_id')
            if (!taskId) {
              return { ok: false, summary: 'Missing task_id for /tasks/$taskId', data: { error: 'task_id is required' } }
            }
            await this.navigateFn({ to: '/tasks/$taskId', params: { taskId } })
            return { ok: true, summary: `Opened task ${taskId}`, data: { route: `/tasks/${taskId}` } }
          }
          if (route === '/specifications/$name') {
            const specName = strArg(input, 'name')
            if (!specName) {
              return { ok: false, summary: 'Missing name for /specifications/$name', data: { error: 'name is required' } }
            }
            await this.navigateFn({ to: '/specifications/$name', params: { name: specName } })
            return { ok: true, summary: `Opened specification ${specName}`, data: { route: `/specifications/${specName}` } }
          }
          if (route === '/content/$topic') {
            const topic = strArg(input, 'topic')
            if (!topic) {
              return { ok: false, summary: 'Missing topic for /content/$topic', data: { error: 'topic is required' } }
            }
            await this.navigateFn({ to: '/content/$topic', params: { topic } })
            return { ok: true, summary: `Opened topic ${topic}`, data: { route: `/content/${topic}` } }
          }
          await this.navigateFn({ to: route })
          return { ok: true, summary: `Navigated to ${route}`, data: { route } }
        }

        case 'ui_write_editor': {
          const specification = typeof input['specification'] === 'string' ? input['specification'] : ''
          const label = strArg(input, 'label')
          if (!specification.trim()) {
            return { ok: false, summary: 'Empty specification', data: { error: 'specification is required' } }
          }
          const previousSpecification = sessionStore.getEditorDraft().text
          const editor = await this.ensureEditorMounted()
          if (label) {
            sessionStore.setEditorDraft({ label })
          }
          if (editor) {
            editor.applyEdit(specification)
            editor.triggerValidate(specification)
          } else {
            sessionStore.setEditorDraft({ text: specification, ...(label ? { label } : {}) })
          }
          const parsed = await outlineIfRead(specification)
          return {
            ok: true,
            summary: `Updated the specification (${parsed.specificationId ?? label ?? 'specification'})`,
            data: {
              applied: true,
              previousSpecification,
              label: label ?? sessionStore.getEditorDraft().label,
              specificationId: parsed.specificationId,
              topic: parsed.topic,
              lineCount: specification.split('\n').length,
              functions: parsed.functions.map((f) => ({ id: f.id, kind: f.kind })),
            },
          }
        }

        case 'ui_reveal_line': {
          const line = intArg(input, 'line')
          const column = intArg(input, 'column') ?? 1
          if (!line || line < 1) {
            return { ok: false, summary: 'Invalid line number', data: { error: 'line must be >= 1' } }
          }
          const editor = await this.ensureEditorMounted()
          if (!editor) {
            return { ok: false, summary: 'Editor not mounted', data: { error: 'Could not open the workbench' } }
          }
          editor.revealPosition(line, column)
          return { ok: true, summary: `Jumped to line ${line}:${column}`, data: { line, column } }
        }

        case 'ui_load_example': {
          const rawName = strArg(input, 'name')
          if (!rawName) {
            return { ok: false, summary: 'Missing example name', data: { error: 'name is required' } }
          }
          const needle = rawName.trim().toLowerCase().replace(/\.dc$/, '')
          const match =
            ACME_GALLERY.find((e) => e.id.toLowerCase() === needle || e.file.toLowerCase() === `${needle}.dc`) ??
            ACME_GALLERY.find(
              (e) =>
                e.id.toLowerCase().includes(needle) ||
                e.specificationId.toLowerCase() === needle ||
                e.title.toLowerCase().includes(needle),
            )
          if (!match) {
            return {
              ok: false,
              summary: `Acme example "${rawName}" not found`,
              data: { available: ACME_GALLERY.map((e) => e.id) },
            }
          }
          sessionStore.loadIntoEditor({
            text: match.text,
            label: match.id,
            resumeNotice: null,
            settings: {},
            defaultFunction: match.defaultFunction,
            defaultArguments: match.defaultArguments,
            savedAnswers: match.savedAnswers,
          })
          const editor = await this.ensureEditorMounted()
          editor?.triggerValidate(match.text)
          return {
            ok: true,
            summary: `Loaded ${match.file} into the workbench`,
            data: {
              id: match.id,
              file: match.file,
              specificationId: match.specificationId,
              defaultFunction: match.defaultFunction,
              defaultArguments: match.defaultArguments,
              savedAnswers: match.savedAnswers.map((a) => ({
                id: a.id,
                label: a.label,
                status: a.status,
                contentType: a.contentType,
              })),
            },
          }
        }

        case 'ui_manage_specifications': {
          const action = strArg(input, 'action')
          const name = strArg(input, 'name')
          if (action === 'list') {
            const list = await listStoredSpecifications()
            return {
              ok: true,
              summary: `${list.length} stored specification${list.length === 1 ? '' : 's'}`,
              data: { specifications: list.map((spec) => ({ name: spec.name, bytes: spec.bytes, modified: spec.modified })) },
            }
          }
          if (action === 'save') {
            const draft = sessionStore.getEditorDraft()
            if (!draft.text.trim()) {
              return { ok: false, summary: 'The workbench is empty, nothing to save', data: { error: 'empty specification' } }
            }
            const target = name ?? draft.stored?.name
            if (!target) {
              return { ok: false, summary: 'Missing name to save under', data: { error: 'name is required for a specification not stored yet' } }
            }
            const opened = draft.stored?.name === target ? draft.stored : null
            // the assistant never replaces a stored text the operator did not open: only a new name, or the text
            // that is open, and that one only while the server still holds what was opened; the server checks both
            let entry
            try {
              entry = await putStoredSpecification(target, draft.text, opened ? { etag: opened.etag } : 'new')
            } catch (error) {
              if (opened === null && error instanceof DcApiError && error.kind === 'changed') {
                return {
                  ok: false,
                  summary: `A specification named "${target}" is already stored`,
                  data: { error: 'the name is taken: open that specification first, or save under another name' },
                }
              }
              throw error
            }
            sessionStore.setEditorDraft({ stored: { name: entry.name, etag: entry.etag, text: draft.text }, label: entry.name })
            return { ok: true, summary: `Saved specification "${entry.name}"`, data: { name: entry.name } }
          }
          if (action === 'open') {
            if (!name) {
              return { ok: false, summary: 'Missing specification name', data: { error: 'name is required for open' } }
            }
            const found = await getStoredSpecification(name)
            sessionStore.loadIntoEditor({
              text: found.text,
              label: found.name,
              stored: { name: found.name, etag: found.etag, text: found.text },
            })
            const editor = await this.ensureEditorMounted()
            editor?.triggerValidate(found.text)
            return { ok: true, summary: `Opened specification "${found.name}"`, data: { name: found.name } }
          }
          return { ok: false, summary: `Unsupported action "${String(action)}"` }
        }

        case 'ui_dry_run': {
          const editor = await this.ensureEditorMounted()
          if (!editor) {
            return { ok: false, summary: 'Could not open Editor for Dry Run', data: { error: 'Editor not mounted' } }
          }
          editor.setActiveTab('dry-run')
          const dryRun = await this.waitFor(() => this.dryRunCtrl)
          if (!dryRun) {
            return { ok: false, summary: 'Dry Run panel did not mount', data: { error: 'Dry Run panel unavailable' } }
          }

          const headers = parseJsonStringRecord(strArg(input, 'headers_json'))
          const args = parseJsonStringRecord(strArg(input, 'arguments_json'))
          const params = parseJsonStringRecord(strArg(input, 'parameters_json'))
          const shouldRun = input['run'] !== false

          // the panel takes only the functions it knows, so it is given the outline of the text as it now is
          await outlineIfRead(sessionStore.getEditorDraft().text)
          await new Promise((resolve) => window.setTimeout(resolve, 0))
          const outcome = await dryRun.configureAndRun({
            functionName: strArg(input, 'function_name'),
            savedAnswerId: strArg(input, 'saved_answer_id'),
            status: intArg(input, 'status'),
            headers,
            body: typeof input['body'] === 'string' ? input['body'] : undefined,
            arguments: args,
            parameters: params,
            run: shouldRun,
          })

          return {
            ok: outcome.ok,
            summary: outcome.summary,
            data: {
              ok: outcome.ok,
              error: outcome.error ?? null,
              result: outcome.result ?? null,
            },
          }
        }

        case 'ui_configure_task': {
          const editor = await this.ensureEditorMounted()
          if (!editor) {
            return { ok: false, summary: 'Could not open Editor for Start Task', data: { error: 'Editor not mounted' } }
          }
          editor.setActiveTab('start')
          const startCtrl = await this.waitFor(() => this.startTaskCtrl)

          const limit = intArg(input, 'limit')
          const readAhead = intArg(input, 'read_ahead')
          const debug = typeof input['debug'] === 'boolean' ? input['debug'] : undefined
          const previous = strArg(input, 'previous')
          const parameters = parseJsonStringRecord(strArg(input, 'parameters_json'))

          const current = sessionStore.getEditorDraft()
          const baseSettings: TaskSettingsParams = { ...current.settings }
          if (limit !== undefined) {
            baseSettings.limit = limit
          } else {
            delete baseSettings.limit
          }
          const nextSettings: TaskSettingsParams = {
            ...baseSettings,
            ...(readAhead !== undefined ? { 'read-ahead': readAhead } : {}),
            ...(debug !== undefined ? { debug } : {}),
            ...(previous !== undefined ? { previous } : {}),
            ...(parameters ? { parameters: { ...(current.settings.parameters ?? {}), ...parameters } } : {}),
          }
          sessionStore.setEditorDraft({ settings: nextSettings })
          startCtrl?.configure(nextSettings)

          const parsed = await outlineIfRead(current.text)
          const summaryBits = [
            limit !== undefined ? `test run limit=${limit}` : 'full collection',
            readAhead !== undefined ? `read-ahead=${readAhead}` : null,
            debug ? 'debug=true' : null,
            previous ? `previous=${previous}` : null,
          ].filter(Boolean)
          return {
            ok: true,
            summary: `Configured Start Task (${summaryBits.join(', ')})`,
            data: {
              specificationId: parsed.specificationId,
              mode: limit !== undefined ? 'limited' : 'full',
              settings: nextSettings,
            },
          }
        }

        default:
          return { ok: false, summary: `Unknown UI tool "${name}"`, data: { error: `Unknown UI tool ${name}` } }
      }
    } catch (err) {
      const message = err instanceof Error ? err.message : String(err)
      return { ok: false, summary: `${name} failed: ${message.slice(0, 80)}`, data: { error: message } }
    }
  }
}

export const uiWorkbenchBridge = new UiWorkbenchBridge()
