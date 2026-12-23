import * as React from 'react'
import { AlertCircle, FlaskConical, Info, Loader2 } from 'lucide-react'
import { dryRunSpecification } from '@/api/endpoints'
import { DcApiError, type Diagnostic, type DryRunRequestBody, type DryRunResult } from '@/api/types'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Switch } from '@/components/ui/switch'
import { Textarea } from '@/components/ui/textarea'
import { uiWorkbenchBridge, type DryRunCommandInput, type DryRunCommandOutcome } from '@/features/ai-assistant/ui-workbench-bridge'
import type { SampleAnswer } from '@/lib/session-store'
import { getDryRunRefusalReason, type ParsedFunction, type ParsedSpecification } from '@/lib/spec-parser'
import { DryRunDiagnosticsList, DryRunResultView } from './DryRunResultView'

export interface DryRunPanelProps {
  text: string
  parsed: ParsedSpecification
  savedAnswers: SampleAnswer[]
  defaultFunction?: string | null
  defaultArguments?: Record<string, string | number | boolean>
}

interface DryRunFormState {
  sourceAnswers: SampleAnswer[]
  sourceDefaultArgs: Record<string, string | number | boolean> | undefined
  selectedFunctionId: string | null
  selectedAnswerId: string
  statusText: string
  headersText: string
  bodyText: string
  useBase64: boolean
  argOverrides: Record<string, string>
  paramOverrides: Record<string, string>
  result: DryRunResult | null
  serverError: string | null
  errorDiagnostics: Diagnostic[]
}

/** The body of a sample as the form holds it: its text, or its bytes in base64 when it is not text. */
function bodyOf(answer: SampleAnswer | undefined): { bodyText: string; useBase64: boolean } {
  return answer?.bodyBase64 ? { bodyText: answer.bodyBase64, useBase64: true } : { bodyText: answer?.body ?? '', useBase64: false }
}

function makeInitialDryRunState(
  savedAnswers: SampleAnswer[],
  defaultArguments: Record<string, string | number | boolean> | undefined,
): DryRunFormState {
  const first = savedAnswers[0]
  const argOverrides: Record<string, string> = {}
  if (defaultArguments) {
    for (const [k, v] of Object.entries(defaultArguments)) {
      argOverrides[k] = String(v)
    }
  }
  return {
    sourceAnswers: savedAnswers,
    sourceDefaultArgs: defaultArguments,
    selectedFunctionId: null,
    selectedAnswerId: first?.id ?? '',
    statusText: String(first?.status ?? 200),
    headersText: first?.contentType
      ? `Content-Type: ${first.contentType}`
      : 'Content-Type: application/json',
    ...bodyOf(first),
    argOverrides,
    paramOverrides: {},
    result: null,
    serverError: null,
    errorDiagnostics: [],
  }
}

function parseHeadersText(raw: string): Record<string, string> {
  const headers: Record<string, string> = {}
  for (const line of raw.split(/\r?\n/)) {
    const trimmed = line.trim()
    if (!trimmed) continue
    const idx = trimmed.indexOf(':')
    if (idx <= 0) continue
    const key = trimmed.slice(0, idx).trim()
    const val = trimmed.slice(idx + 1).trim()
    if (key) {
      headers[key] = val
    }
  }
  return headers
}

function encodeUtf8ToBase64(text: string): string {
  const bytes = new TextEncoder().encode(text)
  let binary = ''
  for (const byte of bytes) {
    binary += String.fromCharCode(byte)
  }
  return btoa(binary)
}

function coerceScalarValue(raw: string): string | number | boolean {
  const trimmed = raw.trim()
  if (trimmed === 'true') return true
  if (trimmed === 'false') return false
  if (/^-?\d+$/.test(trimmed)) return Number(trimmed)
  return raw
}

function getExpectedArgNames(fn: ParsedFunction | undefined): string[] {
  if (!fn) return []
  const names = new Set<string>(fn.params)
  if (fn.kind === 'feed') {
    names.add(fn.startPagingVar || 'page')
  }
  if (fn.kind === 'crawl') {
    names.add('url')
    names.add('depth')
  }
  return Array.from(names)
}

export function DryRunPanel({
  text,
  parsed,
  savedAnswers,
  defaultFunction,
  defaultArguments,
}: DryRunPanelProps) {
  const [form, setForm] = React.useState<DryRunFormState>(() =>
    makeInitialDryRunState(savedAnswers, defaultArguments),
  )
  const [running, setRunning] = React.useState(false)

  const activeForm =
    form.sourceAnswers === savedAnswers && form.sourceDefaultArgs === defaultArguments
      ? form
      : makeInitialDryRunState(savedAnswers, defaultArguments)

  const updateForm = React.useCallback(
    (updater: (current: DryRunFormState) => DryRunFormState) => {
      setForm((prev) => {
        const base =
          prev.sourceAnswers === savedAnswers && prev.sourceDefaultArgs === defaultArguments
            ? prev
            : makeInitialDryRunState(savedAnswers, defaultArguments)
        return updater(base)
      })
    },
    [savedAnswers, defaultArguments],
  )

  // Derive active function cleanly without effects
  const selectedFunctionId =
    activeForm.selectedFunctionId && parsed.functions.some((f) => f.id === activeForm.selectedFunctionId)
      ? activeForm.selectedFunctionId
      : defaultFunction && parsed.functions.some((f) => f.id === defaultFunction)
        ? defaultFunction
        : parsed.functions[0]?.id ?? ''

  const selectedFn = parsed.functions.find((f) => f.id === selectedFunctionId)
  const expectedArgNames = React.useMemo(() => getExpectedArgNames(selectedFn), [selectedFn])

  const effectiveArgs = React.useMemo(() => {
    const out: Record<string, string> = {}
    for (const name of expectedArgNames) {
      const val = activeForm.argOverrides[name]
      if (val !== undefined) {
        out[name] = val
      } else if (
        selectedFn?.kind === 'feed' &&
        selectedFn.startPagingVar === name &&
        selectedFn.startPagingDefault
      ) {
        out[name] = selectedFn.startPagingDefault
      }
    }
    return out
  }, [activeForm.argOverrides, expectedArgNames, selectedFn])

  const refusalReason = getDryRunRefusalReason(parsed, selectedFunctionId || null, effectiveArgs)

  const handleSelectSavedAnswer = (answerId: string) => {
    const found = savedAnswers.find((a) => a.id === answerId)
    if (!found) return
    updateForm((curr) => ({
      ...curr,
      selectedAnswerId: answerId,
      statusText: String(found.status),
      headersText: `Content-Type: ${found.contentType}`,
      ...bodyOf(found),
    }))
  }

  const executeDryRunWithState = React.useCallback(
    async (
      targetFnId: string,
      stateToRun: DryRunFormState,
    ): Promise<DryRunCommandOutcome> => {
      const targetFn = parsed.functions.find((f) => f.id === targetFnId)
      const argNames = getExpectedArgNames(targetFn)
      const resolvedArgs: Record<string, string> = {}
      for (const name of argNames) {
        const val = stateToRun.argOverrides[name]
        if (val !== undefined) {
          resolvedArgs[name] = val
        } else if (
          targetFn?.kind === 'feed' &&
          targetFn.startPagingVar === name &&
          targetFn.startPagingDefault
        ) {
          resolvedArgs[name] = targetFn.startPagingDefault
        }
      }

      const refusal = getDryRunRefusalReason(parsed, targetFnId || null, resolvedArgs)
      if (refusal || !targetFnId) {
        const msg = refusal ?? 'No function available to dry-run.'
        return { ok: false, summary: msg, error: msg }
      }

      setRunning(true)
      updateForm((curr) => ({
        ...curr,
        result: null,
        serverError: null,
        errorDiagnostics: [],
      }))

      const parsedStatus = /^\d{3}$/.test(stateToRun.statusText.trim())
        ? Number(stateToRun.statusText.trim())
        : 200
      const headers = parseHeadersText(stateToRun.headersText)

      const responseInput: DryRunRequestBody['response'] = {
        status: parsedStatus,
        ...(Object.keys(headers).length > 0 ? { headers } : {}),
        ...(stateToRun.useBase64
          ? { bodyBase64: stateToRun.bodyText }
          : { body: stateToRun.bodyText }),
      }

      const parametersPayload: Record<string, string | number | boolean> = {}
      for (const param of parsed.parameters) {
        const val = stateToRun.paramOverrides[param.name] ?? param.defaultValue
        if (val !== undefined && val !== '') {
          parametersPayload[param.name] = coerceScalarValue(val)
        }
      }

      const argumentsPayload: Record<string, string | number | boolean | null> = {}
      for (const name of argNames) {
        const val = resolvedArgs[name]
        if (val !== undefined && val.trim() !== '') {
          argumentsPayload[name] = coerceScalarValue(val)
        }
      }

      const body: DryRunRequestBody = {
        specification: text,
        response: responseInput,
        ...(Object.keys(parametersPayload).length > 0 ? { parameters: parametersPayload } : {}),
        ...(Object.keys(argumentsPayload).length > 0 ? { arguments: argumentsPayload } : {}),
      }

      try {
        const res = await dryRunSpecification(targetFnId, body)
        updateForm((curr) => ({ ...curr, result: res }))
        const itemCount = Array.isArray(res.items) ? res.items.length : 0
        const failure = typeof res.failure === 'string' && res.failure ? res.failure : null
        return {
          ok: !failure,
          summary: failure
            ? `Dry run '${targetFnId}' failed: ${failure.slice(0, 80)}`
            : `Dry run '${targetFnId}': ${itemCount} item${itemCount === 1 ? '' : 's'}${res.next !== undefined && res.next !== null ? `, next=${JSON.stringify(res.next)}` : ''}`,
          result: res,
          error: failure,
        }
      } catch (error) {
        if (error instanceof DcApiError) {
          if (error.kind === 'diagnostics' && error.diagnostics.length > 0) {
            const msg = 'The specification has errors that prevent dry run.'
            updateForm((curr) => ({
              ...curr,
              errorDiagnostics: error.diagnostics,
              serverError: msg,
            }))
            return { ok: false, summary: msg, error: msg }
          }
          const msg = error.serverMessage ?? error.message
          updateForm((curr) => ({
            ...curr,
            serverError: msg,
          }))
          return { ok: false, summary: msg, error: msg }
        }
        const msg = 'Dry run failed. Check that dc is reachable and try again.'
        updateForm((curr) => ({
          ...curr,
          serverError: msg,
        }))
        return { ok: false, summary: msg, error: msg }
      } finally {
        setRunning(false)
      }
    },
    [parsed, text, updateForm],
  )

  const liveSnapshotRef = React.useRef({
    activeForm,
    selectedFunctionId,
    effectiveArgs,
    refusalReason,
    savedAnswers,
    parsed,
  })

  React.useEffect(() => {
    liveSnapshotRef.current = {
      activeForm,
      selectedFunctionId,
      effectiveArgs,
      refusalReason,
      savedAnswers,
      parsed,
    }
  }, [activeForm, selectedFunctionId, effectiveArgs, refusalReason, savedAnswers, parsed])

  React.useEffect(() => {
    return uiWorkbenchBridge.registerDryRun({
      getState: () => {
        const snap = liveSnapshotRef.current
        const res = snap.activeForm.result
        const lastResultSummary = res
          ? `items=${Array.isArray(res.items) ? res.items.length : 0}, next=${JSON.stringify(res.next ?? null)}${res.failure ? `, failure=${res.failure}` : ''}`
          : null
        return {
          selectedFunction: snap.selectedFunctionId,
          selectedAnswerId: snap.activeForm.selectedAnswerId,
          status: snap.activeForm.statusText,
          headers: snap.activeForm.headersText,
          bodyPreview: snap.activeForm.bodyText.slice(0, 2000),
          bodyLength: snap.activeForm.bodyText.length,
          arguments: snap.effectiveArgs,
          parameters: snap.activeForm.paramOverrides,
          refusalReason: snap.refusalReason,
          serverError: snap.activeForm.serverError,
          lastResultSummary,
        }
      },
      configureAndRun: async (cmd: DryRunCommandInput): Promise<DryRunCommandOutcome> => {
        const snap = liveSnapshotRef.current
        let nextState: DryRunFormState = { ...snap.activeForm }

        if (cmd.savedAnswerId) {
          const needle = cmd.savedAnswerId.toLowerCase()
          const matched =
            snap.savedAnswers.find((a) => a.id.toLowerCase() === needle) ??
            snap.savedAnswers.find(
              (a) => a.label.toLowerCase().includes(needle) || a.path.toLowerCase().includes(needle),
            )
          if (matched) {
            nextState = {
              ...nextState,
              selectedAnswerId: matched.id,
              statusText: String(matched.status),
              headersText: `Content-Type: ${matched.contentType}`,
              ...bodyOf(matched),
            }
          }
        }

        const nextFnId =
          cmd.functionName && snap.parsed.functions.some((f) => f.id === cmd.functionName)
            ? cmd.functionName
            : snap.selectedFunctionId

        if (cmd.functionName) {
          nextState = { ...nextState, selectedFunctionId: nextFnId }
        }
        if (cmd.status !== undefined) {
          nextState = { ...nextState, statusText: String(cmd.status) }
        }
        if (cmd.headers) {
          const lines = Object.entries(cmd.headers).map(([k, v]) => `${k}: ${v}`)
          nextState = { ...nextState, headersText: lines.join('\n') }
        }
        if (cmd.body !== undefined) {
          nextState = { ...nextState, bodyText: cmd.body, useBase64: false }
        }
        if (cmd.arguments) {
          nextState = {
            ...nextState,
            argOverrides: { ...nextState.argOverrides, ...cmd.arguments },
          }
        }
        if (cmd.parameters) {
          nextState = {
            ...nextState,
            paramOverrides: { ...nextState.paramOverrides, ...cmd.parameters },
          }
        }

        setForm(nextState)

        if (!cmd.run) {
          return {
            ok: true,
            summary: `Configured Dry Run form for '${nextFnId}'`,
          }
        }
        return executeDryRunWithState(nextFnId, nextState)
      },
    })
  }, [executeDryRunWithState])

  const handleRun = async (event: React.FormEvent) => {
    event.preventDefault()
    await executeDryRunWithState(selectedFunctionId, activeForm)
  }

  return (
    <div className="space-y-4">
      <form onSubmit={handleRun} className="space-y-4" noValidate>
        {/* Function picker */}
        <div className="space-y-1">
          <Label htmlFor="dry-run-function">Function to try</Label>
          {parsed.functions.length === 0 ? (
            <p className="text-xs text-muted-foreground">
              No functions found in the current specification text.
            </p>
          ) : (
            <select
              id="dry-run-function"
              value={selectedFunctionId}
              onChange={(event) => {
                const nextFn = event.target.value
                updateForm((curr) => ({
                  ...curr,
                  selectedFunctionId: nextFn,
                  result: null,
                  serverError: null,
                  errorDiagnostics: [],
                }))
              }}
              className="flex h-9 w-full rounded-md border border-input bg-card px-3 py-1 text-sm text-foreground shadow-xs focus-visible:outline-2 focus-visible:outline-ring"
            >
              {parsed.functions.map((fn) => (
                <option key={fn.id} value={fn.id}>
                  {fn.id} ({fn.kind})
                </option>
              ))}
            </select>
          )}
        </div>

        {/* Function arguments */}
        {expectedArgNames.length > 0 ? (
          <fieldset className="space-y-2 rounded-md border border-border p-3">
            <legend className="px-1 text-xs font-semibold uppercase tracking-wide text-muted-foreground">
              Arguments
            </legend>
            {expectedArgNames.map((argName) => (
              <div key={argName} className="space-y-1">
                <Label htmlFor={`dry-run-arg-${argName}`} className="font-mono text-xs">
                  {argName}
                </Label>
                <Input
                  id={`dry-run-arg-${argName}`}
                  value={effectiveArgs[argName] ?? ''}
                  onChange={(event) => {
                    const nextVal = event.target.value
                    updateForm((curr) => ({
                      ...curr,
                      argOverrides: { ...curr.argOverrides, [argName]: nextVal },
                    }))
                  }}
                  placeholder={
                    selectedFn?.kind === 'feed' &&
                    selectedFn.hasRequestStart &&
                    selectedFn.startPagingVar === argName
                      ? 'Required paging value'
                      : `Value for ${argName}`
                  }
                />
              </div>
            ))}
          </fieldset>
        ) : null}

        {/* Specification parameters */}
        {parsed.parameters.length > 0 ? (
          <fieldset className="space-y-2 rounded-md border border-border p-3">
            <legend className="px-1 text-xs font-semibold uppercase tracking-wide text-muted-foreground">
              Parameters
            </legend>
            {parsed.parameters.map((param) => (
              <div key={param.name} className="space-y-1">
                <Label htmlFor={`dry-run-param-${param.name}`} className="font-mono text-xs">
                  {param.name}
                </Label>
                <Input
                  id={`dry-run-param-${param.name}`}
                  value={activeForm.paramOverrides[param.name] ?? param.defaultValue}
                  onChange={(event) => {
                    const nextVal = event.target.value
                    updateForm((curr) => ({
                      ...curr,
                      paramOverrides: { ...curr.paramOverrides, [param.name]: nextVal },
                    }))
                  }}
                />
              </div>
            ))}
          </fieldset>
        ) : null}

        {/* Saved response */}
        <fieldset className="space-y-3 rounded-md border border-border p-3">
          <legend className="px-1 text-xs font-semibold uppercase tracking-wide text-muted-foreground">
            The answer to try it on
          </legend>

          {savedAnswers.length > 0 ? (
            <div className="space-y-1">
              <Label htmlFor="dry-run-saved-answer">Sample</Label>
              <select
                id="dry-run-saved-answer"
                value={activeForm.selectedAnswerId}
                onChange={(event) => handleSelectSavedAnswer(event.target.value)}
                className="flex h-9 w-full rounded-md border border-input bg-card px-3 py-1 text-sm text-foreground shadow-xs focus-visible:outline-2 focus-visible:outline-ring"
              >
                {savedAnswers.map((ans) => (
                  <option key={ans.id} value={ans.id}>
                    {ans.label}
                  </option>
                ))}
              </select>
            </div>
          ) : (
            <div
              role="note"
              className="flex items-start gap-2 rounded-md border border-border bg-muted/60 p-2.5 text-xs text-muted-foreground"
            >
              <Info className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
              <span>No sample yet. Fetch one under Sample, or enter a status, headers and a body here.</span>
            </div>
          )}

          <div className="grid grid-cols-1 gap-2 sm:grid-cols-3">
            <div className="space-y-1">
              <Label htmlFor="dry-run-status">HTTP status</Label>
              <Input
                id="dry-run-status"
                type="text"
                inputMode="numeric"
                value={activeForm.statusText}
                onChange={(event) => {
                  const nextVal = event.target.value
                  updateForm((curr) => ({ ...curr, statusText: nextVal }))
                }}
              />
            </div>
            <div className="space-y-1 sm:col-span-2">
              <Label htmlFor="dry-run-headers">Response headers (one per line)</Label>
              <Textarea
                id="dry-run-headers"
                rows={2}
                value={activeForm.headersText}
                onChange={(event) => {
                  const nextVal = event.target.value
                  updateForm((curr) => ({ ...curr, headersText: nextVal }))
                }}
                placeholder="Content-Type: application/json"
                className="min-h-9 font-mono text-xs"
              />
            </div>
          </div>

          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex items-center gap-2">
              <Switch
                id="dry-run-base64"
                checked={activeForm.useBase64}
                onCheckedChange={(checked) =>
                  updateForm((curr) => ({ ...curr, useBase64: checked }))
                }
              />
              <Label htmlFor="dry-run-base64" className="text-xs">
                Send as base64 (bodyBase64)
              </Label>
            </div>
            {activeForm.useBase64 ? (
              <Button
                type="button"
                variant="outline"
                size="sm"
                onClick={() =>
                  updateForm((curr) => ({ ...curr, bodyText: encodeUtf8ToBase64(curr.bodyText) }))
                }
              >
                Encode current text
              </Button>
            ) : null}
          </div>

          <div className="space-y-1">
            <Label htmlFor="dry-run-body">
              {activeForm.useBase64 ? 'Response body (base64)' : 'Response body'}
            </Label>
            <Textarea
              id="dry-run-body"
              rows={6}
              value={activeForm.bodyText}
              onChange={(event) => {
                const nextVal = event.target.value
                updateForm((curr) => ({ ...curr, bodyText: nextVal }))
              }}
              spellCheck={false}
              placeholder={activeForm.useBase64 ? 'Base64-encoded bytes...' : '{"orders": []}'}
              className="font-mono text-xs"
            />
          </div>
        </fieldset>

        {/* Client-side refusal explanation (FR-12) */}
        {refusalReason ? (
          <div
            role="status"
            className="flex items-start gap-2 rounded-md border border-amber-700/40 bg-amber-50 p-3 text-xs text-amber-950 dark:border-amber-400/40 dark:bg-amber-950/40 dark:text-amber-100"
          >
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
            <span>{refusalReason}</span>
          </div>
        ) : null}

        <Button
          type="submit"
          disabled={running || Boolean(refusalReason) || !text.trim()}
          className="w-full"
        >
          {running ? (
            <>
              <Loader2 className="h-4 w-4 animate-spin" aria-hidden="true" />
              <span>Trying the page...</span>
            </>
          ) : (
            <>
              <FlaskConical className="h-4 w-4" aria-hidden="true" />
              <span>Try this page</span>
            </>
          )}
        </Button>
      </form>

      {/* Server refusal or diagnostics */}
      {activeForm.serverError ? (
        <div
          role="alert"
          className="space-y-2 rounded-md border border-red-700/40 bg-red-50 p-3 text-xs text-red-950 dark:border-red-400/40 dark:bg-red-950/40 dark:text-red-100"
        >
          <div className="flex items-start gap-2">
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
            <p className="break-words">{activeForm.serverError}</p>
          </div>
          <DryRunDiagnosticsList diagnostics={activeForm.errorDiagnostics} />
        </div>
      ) : null}

      {/* Result view */}
      {activeForm.result ? <DryRunResultView result={activeForm.result} /> : null}
    </div>
  )
}
