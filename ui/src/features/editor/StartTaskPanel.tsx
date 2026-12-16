import * as React from 'react'
import { Link } from '@tanstack/react-router'
import { AlertCircle, CheckCircle2, Info, Loader2, Play } from 'lucide-react'
import { getHealth, getTasks, startTask } from '@/api/endpoints'
import { findStartedTask, type FoundStartedTask } from '@/api/server-workarounds'
import { DcApiError, type Diagnostic, type TaskSettingsParams } from '@/api/types'
import { CodeBlock } from '@/components/shared/CodeBlock'
import { StatusBadge } from '@/components/shared/StatusBadge'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Switch } from '@/components/ui/switch'
import { uiWorkbenchBridge } from '@/features/ai-assistant/ui-workbench-bridge'
import { sessionStore } from '@/lib/session-store'
import type { ParsedSpecification } from '@/lib/spec-parser'
import { getUtf8ByteLength, MAX_SPEC_BYTES } from './uses-helper'

export interface StartTaskPanelProps {
  text: string
  parsed: ParsedSpecification
  initialSettings?: TaskSettingsParams
  resumeNotice?: string | null
  onDiagnosticsFromStart?: (diagnostics: Diagnostic[]) => void
  onFocusProblems?: () => void
  /** Overrideable for unit tests. Defaults to 15 000 ms (FR-09). */
  findTimeoutMs?: number
  /** Overrideable for unit tests. Defaults to 500 ms. */
  findPollIntervalMs?: number
}

type StartOutcome =
  | { kind: 'idle' }
  | { kind: 'starting' }
  | { kind: 'searching' }
  | { kind: 'found'; found: FoundStartedTask }
  | { kind: 'not-found' }
  | {
      kind: 'error'
      code: 'client-validation' | 'diagnostics' | 'bad-setting' | 'conflict' | 'payload-too-large' | 'other'
      message: string
      field?: string | null
      diagnostics?: Diagnostic[]
    }

interface FormState {
  sourceSettings: TaskSettingsParams | undefined
  limitText: string
  readAheadText: string
  debug: boolean
  previous: string
  paramOverrides: Record<string, string>
  fieldErrors: Record<string, string>
  outcome: StartOutcome
}

function makeInitialFormState(initialSettings: TaskSettingsParams | undefined): FormState {
  return {
    sourceSettings: initialSettings,
    limitText: initialSettings?.limit !== undefined ? String(initialSettings.limit) : '',
    readAheadText:
      initialSettings?.['read-ahead'] !== undefined ? String(initialSettings['read-ahead']) : '',
    debug: Boolean(initialSettings?.debug),
    previous: initialSettings?.previous ?? '',
    paramOverrides: { ...(initialSettings?.parameters ?? {}) },
    fieldErrors: {},
    outcome: { kind: 'idle' },
  }
}

function detectNamedField(message: string, paramNames: string[]): string | null {
  const lower = message.toLowerCase()
  if (lower.includes('read-ahead') || lower.includes('readahead')) return 'read-ahead'
  if (lower.includes('limit')) return 'limit'
  if (lower.includes('debug')) return 'debug'
  if (lower.includes('previous')) return 'previous'
  for (const name of paramNames) {
    if (lower.includes(name.toLowerCase())) {
      return `param:${name}`
    }
  }
  return null
}

function sleep(ms: number, signal?: AbortSignal): Promise<void> {
  return new Promise((resolve) => {
    if (signal?.aborted) {
      resolve()
      return
    }
    const timer = window.setTimeout(resolve, ms)
    signal?.addEventListener(
      'abort',
      () => {
        window.clearTimeout(timer)
        resolve()
      },
      { once: true },
    )
  })
}

function describeSpecCollectionMode(parsed: ParsedSpecification): {
  label: string
  detail: string
} {
  if (parsed.hasCrawl) {
    return {
      label: 'Web crawl',
      detail: 'Collects pages in scope; set a previous topic to recrawl only changed pages.',
    }
  }
  if (parsed.hasConnector) {
    return {
      label: 'Connector',
      detail: 'Walks the configured system and stores each entry once by position.',
    }
  }
  if (parsed.hasJourney && parsed.hasBulk) {
    return {
      label: 'Journey + bulk stream',
      detail: 'Runs the job/handshake steps, then streams and splits the bulk file.',
    }
  }
  if (parsed.hasJourney) {
    return {
      label: 'Journey',
      detail: 'Runs the multi-step sequence and stores entries from the collected result.',
    }
  }
  if (parsed.hasBulk) {
    return {
      label: 'Bulk stream',
      detail: 'Streams one large file and splits entries on the fly without loading it whole.',
    }
  }
  if (parsed.hasCarry) {
    return {
      label: 'Incremental feed (carry)',
      detail: 'Pages through changes and carries the cursor so the next run fetches only updates.',
    }
  }
  if (parsed.hasFeed) {
    return {
      label: 'Paged feed',
      detail: 'Pages through the listing to the end, skipping positions already stored on the topic.',
    }
  }
  return {
    label: 'Single request',
    detail: 'Fetches one answer and stores its entries on the topic.',
  }
}

const TEST_LIMIT_PRESETS = [10, 50, 200] as const

export function StartTaskPanel({
  text,
  parsed,
  initialSettings,
  resumeNotice,
  onDiagnosticsFromStart,
  onFocusProblems,
  findTimeoutMs = 15_000,
  findPollIntervalMs = 500,
}: StartTaskPanelProps) {
  const [form, setForm] = React.useState<FormState>(() => makeInitialFormState(initialSettings))
  const abortRef = React.useRef<AbortController | null>(null)

  React.useEffect(() => {
    return () => {
      abortRef.current?.abort()
    }
  }, [])

  // Derive active form state so new initialSettings (e.g. "Run again" or Gallery) reset cleanly without an effect.
  const activeForm =
    form.sourceSettings === initialSettings ? form : makeInitialFormState(initialSettings)

  const updateForm = (updater: (current: FormState) => FormState) => {
    setForm((prev) => {
      const base =
        prev.sourceSettings === initialSettings ? prev : makeInitialFormState(initialSettings)
      return updater(base)
    })
  }

  const submitTaskRef = React.useRef<() => Promise<void>>(async () => {})
  const liveFormRef = React.useRef(activeForm)

  const executeSubmit = async (formSnap: FormState) => {
    abortRef.current?.abort()
    const controller = new AbortController()
    abortRef.current = controller

    const errors: Record<string, string> = {}

    if (!text.trim()) {
      updateForm((curr) => ({
        ...curr,
        outcome: {
          kind: 'error',
          code: 'client-validation',
          message: 'Paste or open a specification before starting a task.',
        },
      }))
      return
    }

    if (getUtf8ByteLength(text) > MAX_SPEC_BYTES) {
      updateForm((curr) => ({
        ...curr,
        outcome: {
          kind: 'error',
          code: 'payload-too-large',
          message:
            'The specification is larger than the 16 MiB limit the server reads. Reduce its size and try again.',
        },
      }))
      return
    }

    let parsedLimit: number | undefined
    if (formSnap.limitText.trim() !== '') {
      const trimmed = formSnap.limitText.trim()
      if (!/^-?\d+$/.test(trimmed) || Number(trimmed) < 1) {
        errors.limit = 'Limit must be a whole number of 1 or more.'
      } else {
        parsedLimit = Number(trimmed)
      }
    }

    let parsedReadAhead: number | undefined
    if (formSnap.readAheadText.trim() !== '') {
      const trimmed = formSnap.readAheadText.trim()
      if (!/^-?\d+$/.test(trimmed) || Number(trimmed) < 0) {
        errors['read-ahead'] = 'Read-ahead must be a whole number of 0 or more.'
      } else {
        parsedReadAhead = Number(trimmed)
      }
    }

    if (Object.keys(errors).length > 0) {
      updateForm((curr) => ({
        ...curr,
        fieldErrors: errors,
        outcome: {
          kind: 'error',
          code: 'client-validation',
          message: Object.values(errors)[0]!,
          field: Object.keys(errors)[0],
        },
      }))
      return
    }

    updateForm((curr) => ({ ...curr, fieldErrors: {}, outcome: { kind: 'starting' } }))

    const parametersToSend: Record<string, string> = {}
    for (const param of parsed.parameters) {
      const raw = formSnap.paramOverrides[param.name] ?? param.defaultValue
      if (raw !== undefined && raw.trim() !== '') {
        parametersToSend[param.name] = raw.trim()
      }
    }

    const settings: TaskSettingsParams = {
      ...(parsedLimit !== undefined ? { limit: parsedLimit } : {}),
      ...(parsedReadAhead !== undefined ? { 'read-ahead': parsedReadAhead } : {}),
      ...(formSnap.debug ? { debug: true } : {}),
      ...(parsed.hasCrawl && formSnap.previous.trim() !== ''
        ? { previous: formSnap.previous.trim() }
        : {}),
      ...(Object.keys(parametersToSend).length > 0 ? { parameters: parametersToSend } : {}),
    }

    let beforeIds = new Set<string>()
    try {
      const existing = await getTasks(controller.signal)
      beforeIds = new Set(existing.map((t) => t['task-id']))
    } catch {
      // Proceed even if pre-snapshot fails; PUT /tasks will surface auth/network errors.
    }

    const startedAfterMs = Date.now()
    const specId = parsed.specificationId ?? 'unknown'

    try {
      const startRes = await startTask(text, settings, controller.signal)

      sessionStore.recordRun({
        taskId: startRes.taskId,
        specificationId: specId,
        specificationText: text,
        settings,
        startedAtMs: startedAfterMs,
      })

      updateForm((curr) => ({ ...curr, outcome: { kind: 'searching' } }))

      const deadline = Date.now() + findTimeoutMs
      let found: FoundStartedTask | null = null

      while (!controller.signal.aborted) {
        try {
          const [tasks, health] = await Promise.all([
            getTasks(controller.signal),
            getHealth(undefined, controller.signal),
          ])
          found = findStartedTask({
            beforeIds,
            specId: parsed.specificationId,
            startedAfterMs,
            tasks,
            history: Array.isArray(health['worker-history']) ? health['worker-history'] : [],
            returnedTaskId: startRes.taskId,
          })
          if (found) {
            break
          }
        } catch {
          // Keep polling until deadline unless aborted
        }

        if (Date.now() >= deadline) {
          break
        }
        await sleep(findPollIntervalMs, controller.signal)
      }

      if (controller.signal.aborted) return

      if (found) {
        if (found.taskId) {
          sessionStore.recordRun({
            taskId: found.taskId,
            specificationId: specId,
            specificationText: text,
            settings,
            startedAtMs: startedAfterMs,
          })
        }
        updateForm((curr) => ({ ...curr, outcome: { kind: 'found', found } }))
      } else {
        updateForm((curr) => ({ ...curr, outcome: { kind: 'not-found' } }))
      }
    } catch (error) {
      if (error instanceof DOMException && error.name === 'AbortError') return

      if (error instanceof DcApiError) {
        if (error.kind === 'diagnostics' && error.diagnostics.length > 0) {
          onDiagnosticsFromStart?.(error.diagnostics)
          updateForm((curr) => ({
            ...curr,
            outcome: {
              kind: 'error',
              code: 'diagnostics',
              message: 'The specification has errors that must be fixed before starting a task.',
              diagnostics: error.diagnostics,
            },
          }))
          return
        }

        if (error.kind === 'conflict') {
          const msg =
            parsed.hasCrawl && formSnap.previous.trim()
              ? 'A running task already holds this topic or the earlier crawl topic.'
              : 'A running task already holds this topic.'
          updateForm((curr) => ({
            ...curr,
            outcome: {
              kind: 'error',
              code: 'conflict',
              message: msg,
              field: parsed.hasCrawl && formSnap.previous.trim() ? 'previous' : null,
            },
          }))
          return
        }

        if (error.kind === 'payload-too-large') {
          updateForm((curr) => ({
            ...curr,
            outcome: {
              kind: 'error',
              code: 'payload-too-large',
              message: 'The specification is larger than the 16 MiB limit the server reads.',
            },
          }))
          return
        }

        if (error.kind === 'bad-request') {
          const msg = error.serverMessage ?? error.message
          const namedField = detectNamedField(
            msg,
            parsed.parameters.map((p) => p.name),
          )
          updateForm((curr) => ({
            ...curr,
            fieldErrors: namedField ? { [namedField]: msg } : {},
            outcome: {
              kind: 'error',
              code: 'bad-setting',
              message: msg,
              field: namedField,
            },
          }))
          return
        }

        updateForm((curr) => ({
          ...curr,
          outcome: {
            kind: 'error',
            code: 'other',
            message: error.message,
          },
        }))
        return
      }

      updateForm((curr) => ({
        ...curr,
        outcome: {
          kind: 'error',
          code: 'other',
          message: 'Could not start the task. Check the server and try again.',
        },
      }))
    }
  }

  React.useEffect(() => {
    liveFormRef.current = activeForm
    submitTaskRef.current = () => executeSubmit(liveFormRef.current)
  })

  React.useEffect(() => {
    return uiWorkbenchBridge.registerStartTask({
      getState: () => ({
        limit: liveFormRef.current.limitText,
        readAhead: liveFormRef.current.readAheadText,
        debug: liveFormRef.current.debug,
        previous: liveFormRef.current.previous,
        parameters: liveFormRef.current.paramOverrides,
        outcomeKind: liveFormRef.current.outcome.kind,
      }),
      configure: (settings) => {
        setForm((prev) => ({
          ...prev,
          limitText: settings.limit !== undefined ? String(settings.limit) : '',
          readAheadText:
            settings['read-ahead'] !== undefined ? String(settings['read-ahead']) : prev.readAheadText,
          debug: settings.debug !== undefined ? Boolean(settings.debug) : prev.debug,
          previous: settings.previous !== undefined ? settings.previous : prev.previous,
          paramOverrides: settings.parameters
            ? { ...prev.paramOverrides, ...settings.parameters }
            : prev.paramOverrides,
          fieldErrors: {},
        }))
      },
      submit: () => submitTaskRef.current(),
    })
  }, [])

  const handleSubmit = async (event: React.FormEvent) => {
    event.preventDefault()
    await executeSubmit(activeForm)
  }

  const { outcome, fieldErrors } = activeForm
  const busy = outcome.kind === 'starting' || outcome.kind === 'searching'
  const isLimitedRun = activeForm.limitText.trim() !== ''
  const specMode = describeSpecCollectionMode(parsed)

  const selectFullCollection = () => {
    updateForm((curr) => {
      const nextErrors = { ...curr.fieldErrors }
      delete nextErrors.limit
      return { ...curr, limitText: '', fieldErrors: nextErrors }
    })
  }

  const selectLimitedRun = (preset = 20) => {
    updateForm((curr) => {
      const nextErrors = { ...curr.fieldErrors }
      delete nextErrors.limit
      return {
        ...curr,
        limitText: curr.limitText.trim() !== '' ? curr.limitText : String(preset),
        fieldErrors: nextErrors,
      }
    })
  }

  return (
    <form onSubmit={handleSubmit} className="space-y-4" noValidate>
      {text.trim() ? (
        <div className="space-y-1 rounded-md border border-border bg-muted/40 p-2.5 text-xs">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <Badge variant="secondary" className="text-[11px]">
              {specMode.label}
            </Badge>
            {parsed.topic ? (
              <span className="font-mono text-[11px] text-muted-foreground">topic: {parsed.topic}</span>
            ) : null}
          </div>
          <p className="text-muted-foreground">{specMode.detail}</p>
        </div>
      ) : null}

      {resumeNotice ? (
        <div
          role="status"
          className="flex items-start gap-2 rounded-md border border-sky-700/40 bg-sky-50 p-3 text-sm text-sky-950 dark:border-sky-400/40 dark:bg-sky-950/40 dark:text-sky-100"
        >
          <Info className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>{resumeNotice}</span>
        </div>
      ) : null}

      {/* Dynamic specification parameter fields (FR-08) */}
      {parsed.parameters.length > 0 ? (
        <fieldset className="space-y-3 rounded-md border border-border p-3">
          <legend className="px-1 text-xs font-semibold uppercase tracking-wide text-muted-foreground">
            Parameters
          </legend>
          {parsed.parameters.map((param) => {
            const fieldKey = `param:${param.name}`
            const errorMsg = fieldErrors[fieldKey]
            const inputId = `start-param-${param.name}`
            const value = activeForm.paramOverrides[param.name] ?? param.defaultValue
            return (
              <div key={param.name} className="space-y-1">
                <div className="flex items-center justify-between gap-2">
                  <Label htmlFor={inputId} className="font-mono text-xs">
                    {param.name}
                  </Label>
                  <span className="text-xs text-muted-foreground">{param.kind}</span>
                </div>
                <Input
                  id={inputId}
                  value={value}
                  onChange={(event) => {
                    const nextVal = event.target.value
                    updateForm((curr) => ({
                      ...curr,
                      paramOverrides: { ...curr.paramOverrides, [param.name]: nextVal },
                    }))
                  }}
                  aria-invalid={Boolean(errorMsg)}
                  aria-describedby={errorMsg ? `${inputId}-err` : undefined}
                />
                {errorMsg ? (
                  <p id={`${inputId}-err`} className="text-xs text-red-800 dark:text-red-300">
                    {errorMsg}
                  </p>
                ) : null}
              </div>
            )
          })}
        </fieldset>
      ) : null}

      {/* Run mode & task settings (FR-08) */}
      <fieldset className="space-y-3 rounded-md border border-border p-3">
        <legend className="px-1 text-xs font-semibold uppercase tracking-wide text-muted-foreground">
          Run mode &amp; task settings
        </legend>

        <div className="space-y-1.5">
          <div role="group" aria-label="Collection run mode" className="grid grid-cols-2 gap-1.5">
            <Button
              type="button"
              size="sm"
              variant={!isLimitedRun ? 'default' : 'outline'}
              aria-pressed={!isLimitedRun}
              onClick={selectFullCollection}
              className="h-8 text-xs"
            >
              Full collection
            </Button>
            <Button
              type="button"
              size="sm"
              variant={isLimitedRun ? 'default' : 'outline'}
              aria-pressed={isLimitedRun}
              onClick={() => selectLimitedRun(20)}
              className="h-8 text-xs"
            >
              Test run (limit)
            </Button>
          </div>
          <p className="text-xs text-muted-foreground">
            {isLimitedRun
              ? 'Stops early after the chosen entry count so you can verify the specification first.'
              : 'Collects everything the specification reaches; resumes after a stop and skips positions already stored.'}
          </p>
        </div>

        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
          <div className="space-y-1">
            <Label htmlFor="start-limit">Limit (entries, 1 or more)</Label>
            <Input
              id="start-limit"
              type="text"
              inputMode="numeric"
              placeholder="No limit (full collection)"
              value={activeForm.limitText}
              onChange={(event) => {
                const nextVal = event.target.value
                updateForm((curr) => {
                  const nextErrors = { ...curr.fieldErrors }
                  delete nextErrors.limit
                  return { ...curr, limitText: nextVal, fieldErrors: nextErrors }
                })
              }}
              aria-invalid={Boolean(fieldErrors.limit)}
              aria-describedby={fieldErrors.limit ? 'start-limit-error' : undefined}
            />
            <div className="flex flex-wrap items-center gap-1 pt-0.5">
              {TEST_LIMIT_PRESETS.map((preset) => (
                <button
                  key={preset}
                  type="button"
                  onClick={() =>
                    updateForm((curr) => {
                      const nextErrors = { ...curr.fieldErrors }
                      delete nextErrors.limit
                      return { ...curr, limitText: String(preset), fieldErrors: nextErrors }
                    })
                  }
                  className="rounded border border-border bg-muted/40 px-1.5 py-0.5 font-mono text-[11px] text-muted-foreground hover:bg-muted hover:text-foreground cursor-pointer"
                >
                  {preset}
                </button>
              ))}
              {isLimitedRun ? (
                <button
                  type="button"
                  onClick={selectFullCollection}
                  className="rounded border border-border bg-muted/40 px-1.5 py-0.5 text-[11px] text-muted-foreground hover:bg-muted hover:text-foreground cursor-pointer"
                >
                  Clear (full)
                </button>
              ) : null}
            </div>
            {fieldErrors.limit ? (
              <p id="start-limit-error" className="text-xs text-red-800 dark:text-red-300">
                {fieldErrors.limit}
              </p>
            ) : null}
          </div>

          <div className="space-y-1">
            <Label htmlFor="start-read-ahead">Read-ahead (pages, 0 or more)</Label>
            <Input
              id="start-read-ahead"
              type="text"
              inputMode="numeric"
              placeholder="Server default (0)"
              value={activeForm.readAheadText}
              onChange={(event) => {
                const nextVal = event.target.value
                updateForm((curr) => {
                  const nextErrors = { ...curr.fieldErrors }
                  delete nextErrors['read-ahead']
                  return { ...curr, readAheadText: nextVal, fieldErrors: nextErrors }
                })
              }}
              aria-invalid={Boolean(fieldErrors['read-ahead'])}
              aria-describedby={fieldErrors['read-ahead'] ? 'start-read-ahead-error' : undefined}
            />
            {fieldErrors['read-ahead'] ? (
              <p id="start-read-ahead-error" className="text-xs text-red-800 dark:text-red-300">
                {fieldErrors['read-ahead']}
              </p>
            ) : null}
          </div>
        </div>

        <div className="flex items-center justify-between gap-3 pt-1">
          <div>
            <Label htmlFor="start-debug">Debug mode</Label>
            <p className="text-xs text-muted-foreground">Log every fetched answer in the server log (secrets masked).</p>
          </div>
          <Switch
            id="start-debug"
            checked={activeForm.debug}
            onCheckedChange={(checked) => updateForm((curr) => ({ ...curr, debug: checked }))}
          />
        </div>

        {/* FR-26: Compare with earlier crawl (ONLY shown when specification has a crawl) */}
        {parsed.hasCrawl ? (
          <div className="space-y-1 border-t border-border pt-3">
            <Label htmlFor="start-previous">Compare with earlier crawl (previous topic)</Label>
            <Input
              id="start-previous"
              value={activeForm.previous}
              onChange={(event) => {
                const nextVal = event.target.value
                updateForm((curr) => ({ ...curr, previous: nextVal }))
              }}
              placeholder="e.g. acme-site-1"
              aria-invalid={Boolean(fieldErrors.previous)}
              aria-describedby={fieldErrors.previous ? 'start-previous-error' : 'start-previous-hint'}
            />
            <p id="start-previous-hint" className="text-xs text-muted-foreground">
              Recrawl mode: unchanged pages from that topic are skipped without storing the document twice.
            </p>
            {fieldErrors.previous ? (
              <p id="start-previous-error" className="text-xs text-red-800 dark:text-red-300">
                {fieldErrors.previous}
              </p>
            ) : null}
          </div>
        ) : null}
      </fieldset>

      <div className="space-y-2">
        <div className="flex items-center justify-between gap-2 text-xs text-muted-foreground">
          <span>
            {isLimitedRun
              ? `Will run as test run (limit ${activeForm.limitText.trim()} entries)`
              : parsed.hasCrawl && activeForm.previous.trim()
                ? `Will run as recrawl against ${activeForm.previous.trim()}`
                : 'Will run as full collection (no limit)'}
          </span>
        </div>

        <Button type="submit" disabled={busy} className="w-full">
          {busy ? (
            <>
              <Loader2 className="h-4 w-4 animate-spin" aria-hidden="true" />
              <span>{outcome.kind === 'searching' ? 'Started — locating task...' : 'Starting task...'}</span>
            </>
          ) : (
            <>
              <Play className="h-4 w-4" aria-hidden="true" />
              <span>Start task</span>
            </>
          )}
        </Button>
      </div>

      {/* Start outcome & refusals (FR-09, FR-10) */}
      {outcome.kind === 'searching' ? (
        <div role="status" className="flex items-center gap-2 rounded-md border border-border bg-muted/50 p-3 text-sm">
          <Loader2 className="h-4 w-4 animate-spin shrink-0" aria-hidden="true" />
          <span>Started. Looking for the new task in running tasks and history...</span>
        </div>
      ) : null}

      {outcome.kind === 'found' ? (
        outcome.found.location === 'running' ? (
          <div
            role="status"
            className="space-y-2 rounded-md border border-emerald-700/40 bg-emerald-50 p-3 text-sm text-emerald-950 dark:border-emerald-400/40 dark:bg-emerald-950/40 dark:text-emerald-100"
          >
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2 font-semibold">
                <CheckCircle2 className="h-4 w-4 shrink-0" aria-hidden="true" />
                <span>Started</span>
              </div>
              <StatusBadge tone="running" label="RUNNING" />
            </div>
            <p className="font-mono text-xs break-all">Task ID: {outcome.found.taskId}</p>
            <div className="flex flex-wrap gap-2">
              <Link
                to="/tasks/$taskId"
                params={{ taskId: outcome.found.taskId }}
                className="text-xs font-medium text-primary underline underline-offset-2"
              >
                Open task detail
              </Link>
              <Link to="/tasks" className="text-xs font-medium text-primary underline underline-offset-2">
                View all tasks
              </Link>
            </div>
          </div>
        ) : outcome.found.worker.status === 'FAILED' ? (
          <div
            role="alert"
            className="space-y-2 rounded-md border border-red-700/40 bg-red-50 p-3 text-sm text-red-950 dark:border-red-400/40 dark:bg-red-950/40 dark:text-red-100"
          >
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2 font-semibold">
                <AlertCircle className="h-4 w-4 shrink-0" aria-hidden="true" />
                <span>Failed to start</span>
              </div>
              <StatusBadge tone="danger" label="FAILED" />
            </div>
            {outcome.found.worker['failure-cause'] ? (
              <CodeBlock label="Failure cause" text={outcome.found.worker['failure-cause']} maxHeightClass="max-h-40" />
            ) : (
              <p className="text-xs">The task ended immediately with status FAILED.</p>
            )}
            <Link to="/tasks" className="inline-block text-xs font-medium text-primary underline underline-offset-2">
              Open History on Tasks
            </Link>
          </div>
        ) : (
          <div
            role="status"
            className="space-y-2 rounded-md border border-emerald-700/40 bg-emerald-50 p-3 text-sm text-emerald-950 dark:border-emerald-400/40 dark:bg-emerald-950/40 dark:text-emerald-100"
          >
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2 font-semibold">
                <CheckCircle2 className="h-4 w-4 shrink-0" aria-hidden="true" />
                <span>Started and finished ({outcome.found.worker.status})</span>
              </div>
              <StatusBadge
                tone={outcome.found.worker.status === 'COMPLETED' ? 'success' : 'neutral'}
                label={outcome.found.worker.status}
              />
            </div>
            <p className="text-xs">
              Specification <span className="font-mono">{outcome.found.worker.specificationId}</span> finished quickly and is recorded in History.
            </p>
            <Link to="/tasks" className="inline-block text-xs font-medium text-primary underline underline-offset-2">
              View in History
            </Link>
          </div>
        )
      ) : null}

      {outcome.kind === 'not-found' ? (
        <div
          role="status"
          className="space-y-1.5 rounded-md border border-amber-700/40 bg-amber-50 p-3 text-sm text-amber-950 dark:border-amber-400/40 dark:bg-amber-950/40 dark:text-amber-100"
        >
          <p className="font-medium">Started, but not found; check History</p>
          <Link to="/tasks" className="inline-block text-xs font-medium text-primary underline underline-offset-2">
            Open Tasks and History
          </Link>
        </div>
      ) : null}

      {outcome.kind === 'error' ? (
        <div
          role="alert"
          className="space-y-2 rounded-md border border-red-700/40 bg-red-50 p-3 text-sm text-red-950 dark:border-red-400/40 dark:bg-red-950/40 dark:text-red-100"
        >
          <div className="flex items-start gap-2">
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
            <p className="break-words">{outcome.message}</p>
          </div>

          {outcome.code === 'diagnostics' && onFocusProblems ? (
            <Button type="button" variant="outline" size="sm" onClick={onFocusProblems}>
              Jump to problems ({outcome.diagnostics?.length ?? 0})
            </Button>
          ) : null}

          {outcome.code === 'conflict' ? (
            <Link to="/tasks" className="inline-block text-xs font-medium text-primary underline underline-offset-2">
              Open running tasks
            </Link>
          ) : null}
        </div>
      ) : null}
    </form>
  )
}
