import * as React from 'react'
import { Link } from '@tanstack/react-router'
import { useQueryClient } from '@tanstack/react-query'
import { AlignLeft, ChevronLeft, Download, Loader2, Save, Sparkles } from 'lucide-react'
import { formatSpecification, putStoredSpecification, validateSpecification } from '@/api/endpoints'
import { queryKeys } from '@/api/queries'
import { DcApiError, type Diagnostic } from '@/api/types'
import { Chip, Notice } from '@/components/shared'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { aiStore, uiWorkbenchBridge, useAiAvailability } from '@/features/ai-assistant'
import { DryRunPanel } from '@/features/dry-run'
import { DiagnosticsPanel, type ValidationViewState } from '@/features/editor/DiagnosticsPanel'
import { SpecEditor, type SpecEditorHandle } from '@/features/editor/SpecEditor'
import { StartTaskPanel } from '@/features/editor/StartTaskPanel'
import { cn } from '@/lib/cn'
import { sessionStore } from '@/lib/session-store'
import { parseSpecification } from '@/lib/spec-parser'
import { GuideSteps, Outline } from './GuidePanel'
import { SamplePanel } from './SamplePanel'
import { firstFunction, GUIDES, storedNameOf, writeText, type GuideStep, type WayId } from './ways'

type Evidence = 'problems' | 'sample' | 'page' | 'run'

const EVIDENCE: Array<{ id: Evidence; label: string; what: string }> = [
  { id: 'problems', label: 'Problems', what: 'The server’s validation of the specification' },
  { id: 'sample', label: 'Sample', what: 'A real response from the source' },
  { id: 'page', label: 'Dry run', what: 'What one page would store, without sending a request' },
  { id: 'run', label: 'Run', what: 'Start the collection' },
]

const STORED_NAME = /^[A-Za-z0-9][A-Za-z0-9._-]{0,99}$/

function useDraft() {
  return React.useSyncExternalStore(
    (listener) => sessionStore.subscribe(listener),
    () => sessionStore.getEditorDraft(),
  )
}

function download(name: string, text: string) {
  const url = URL.createObjectURL(new Blob([text], { type: 'text/plain;charset=utf-8' }))
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = `${name}.dc`
  anchor.click()
  URL.revokeObjectURL(url)
}

export interface WorkbenchProps {
  validationDebounceMs?: number
  forcePlainEditor?: boolean
  /** The evidence to open with. */
  show?: Evidence
}

/**
 * The workbench: the text of one specification in the middle, the steps that build it (or its outline) on the left,
 * and on the right what shows that it holds: the server's check, a real answer of the source, a page tried against
 * it, and the run.
 */
export function Workbench({ validationDebounceMs = 800, forcePlainEditor, show }: WorkbenchProps = {}) {
  const queryClient = useQueryClient()
  const draft = useDraft()
  const [evidence, setEvidence] = React.useState<Evidence>(show ?? 'problems')
  const [stepId, setStepId] = React.useState<string>('source')
  const [validation, setValidation] = React.useState<ValidationViewState>({ status: 'idle' })
  const [saving, setSaving] = React.useState(false)
  const [saveOpen, setSaveOpen] = React.useState(false)
  // the name the server refused to store under because it is in use
  const [takenName, setTakenName] = React.useState<string | null>(null)
  const [saveName, setSaveName] = React.useState('')
  const [notice, setNotice] = React.useState<{ tone: 'plain' | 'warn' | 'danger'; title: string; body?: string } | null>(null)
  const [formatting, setFormatting] = React.useState(false)

  const editorRef = React.useRef<SpecEditorHandle | null>(null)
  const problemsRef = React.useRef<HTMLDivElement | null>(null)
  const abortRef = React.useRef<AbortController | null>(null)
  const evidenceRef = React.useRef<Evidence>(evidence)

  const parsed = React.useMemo(() => parseSpecification(draft.text), [draft.text])
  const guide = draft.guide
  const steps: GuideStep[] = guide ? (GUIDES[guide.way] ?? []) : []
  const step = steps.find((candidate) => candidate.id === stepId) ?? steps[0]
  const dirty = sessionStore.isDirty()
  const { available: aiAvailable } = useAiAvailability()

  React.useEffect(() => {
    evidenceRef.current = evidence
  }, [evidence])

  const check = React.useCallback(async (text: string) => {
    abortRef.current?.abort()
    if (!text.trim()) {
      setValidation({ status: 'idle' })
      return
    }
    const controller = new AbortController()
    abortRef.current = controller
    setValidation({ status: 'checking' })
    try {
      const answer = await validateSpecification(text, undefined, controller.signal)
      if (controller.signal.aborted) return
      const diagnostics = answer.diagnostics ?? []
      setValidation(
        !answer.valid
          ? { status: 'invalid', diagnostics }
          : diagnostics.length > 0
            ? { status: 'valid-with-warnings', diagnostics }
            : { status: 'valid', diagnostics },
      )
    } catch (error) {
      if (error instanceof DOMException && error.name === 'AbortError') return
      if (error instanceof DcApiError && error.kind === 'diagnostics' && error.diagnostics.length > 0) {
        setValidation({ status: 'invalid', diagnostics: error.diagnostics })
        return
      }
      setValidation({
        status: 'error',
        message:
          error instanceof DcApiError
            ? (error.serverMessage ?? error.message)
            : 'Could not reach the server to validate the specification.',
      })
    }
  }, [])

  React.useEffect(() => {
    if (!draft.text.trim()) {
      abortRef.current?.abort()
      return
    }
    const timer = window.setTimeout(() => void check(draft.text), validationDebounceMs)
    return () => window.clearTimeout(timer)
  }, [draft.text, validationDebounceMs, check])

  React.useEffect(() => () => abortRef.current?.abort(), [])

  const hasText = draft.text.trim() !== ''
  const shownValidation: ValidationViewState = React.useMemo(
    () => (hasText ? validation : { status: 'idle' }),
    [hasText, validation],
  )
  const diagnostics: Diagnostic[] = React.useMemo(
    () =>
      shownValidation.status === 'valid' ||
      shownValidation.status === 'valid-with-warnings' ||
      shownValidation.status === 'invalid'
        ? shownValidation.diagnostics
        : [],
    [shownValidation],
  )
  const errors = diagnostics.filter((diagnostic) => diagnostic.severity === 'ERROR').length
  const warnings = diagnostics.length - errors

  React.useEffect(() => {
    aiStore.setEditorDiagnostics(diagnostics)
  }, [diagnostics])

  React.useEffect(() => {
    const apply = (next: string) => {
      if (editorRef.current) {
        editorRef.current.applyEdit(next)
      } else {
        sessionStore.setEditorDraft({ text: next })
      }
    }
    aiStore.registerApplyEditHandler(apply)
    const unregister = uiWorkbenchBridge.registerEditor({
      applyEdit: apply,
      revealPosition: (line, column = 1) => editorRef.current?.revealPosition(line, column),
      getSelectionInfo: () => editorRef.current?.getSelectionInfo() ?? null,
      setActiveTab: (tab) => setEvidence(tab === 'start' ? 'run' : 'page'),
      getActiveTab: () => (evidenceRef.current === 'run' ? 'start' : 'dry-run'),
      triggerValidate: (text) => void check(text),
    })
    return () => {
      aiStore.registerApplyEditHandler(null)
      unregister()
    }
  }, [check])

  const onText = (next: string) => {
    const current = sessionStore.getEditorDraft()
    if (current.guide && !current.guide.detached && next !== writeText(current.guide.way as WayId, current.guide.form)) {
      sessionStore.setEditorDraft({ text: next, guide: { ...current.guide, detached: true } })
    } else {
      sessionStore.setEditorDraft({ text: next })
    }
  }

  const onForm = (changes: Record<string, string | number | boolean>) => {
    const current = sessionStore.getEditorDraft()
    if (!current.guide || current.guide.detached) return
    const form = { ...current.guide.form, ...changes }
    // a query typed by hand no longer stands at the place chosen in the sample
    for (const name of Object.keys(changes)) {
      if (!name.endsWith('Path') && !(`${name}Path` in changes)) delete form[`${name}Path`]
    }
    sessionStore.setEditorDraft({
      text: writeText(current.guide.way as WayId, form),
      guide: { ...current.guide, form },
      defaultFunction: firstFunction(current.guide.way as WayId, form),
    })
  }

  const onStep = (next: GuideStep) => {
    setStepId(next.id)
    setEvidence(next.proof === 'text' ? 'problems' : next.proof)
  }

  const reattach = () => {
    const current = sessionStore.getEditorDraft()
    if (!current.guide) return
    sessionStore.setEditorDraft({
      text: writeText(current.guide.way as WayId, current.guide.form),
      guide: { ...current.guide, detached: false },
    })
  }

  const store = async (name: string, replace = false) => {
    const current = sessionStore.getEditorDraft()
    setSaving(true)
    setNotice(null)
    try {
      const opened = current.stored?.name === name ? current.stored : null
      const entry = await putStoredSpecification(
        name,
        current.text,
        replace ? 'none' : opened ? { etag: opened.etag } : 'new',
      )
      sessionStore.setEditorDraft({ stored: { name: entry.name, etag: entry.etag, text: current.text }, label: entry.name })
      void queryClient.invalidateQueries({ queryKey: queryKeys.storedSpecifications() })
      setSaveOpen(false)
    } catch (error) {
      if (error instanceof DcApiError && error.kind === 'changed' && current.stored?.name !== name) {
        setTakenName(name)
        return
      }
      if (error instanceof DcApiError && error.kind === 'changed') {
        setNotice({
          tone: 'warn',
          title: `${name} changed on the server since you opened it`,
          body: 'Open it again from Specifications to see the other version, or save under another name.',
        })
      } else if (error instanceof DcApiError && error.kind === 'not-found') {
        setNotice({
          tone: 'warn',
          title: 'This server stores no specifications',
          body: 'Its operator sets data.collector.specifications.directory. Until then, download the specification to keep it.',
        })
      } else {
        setNotice({
          tone: 'danger',
          title: 'The specification was not saved',
          body: error instanceof DcApiError ? (error.serverMessage ?? error.message) : undefined,
        })
      }
      setSaveOpen(false)
    } finally {
      setSaving(false)
    }
  }

  const onSave = () => {
    if (draft.stored) {
      void store(draft.stored.name)
    } else {
      setSaveName(storedNameOf(parsed.specificationId, draft.label))
      setTakenName(null)
      setSaveOpen(true)
    }
  }

  const onFormat = async () => {
    setFormatting(true)
    setNotice(null)
    try {
      const answer = await formatSpecification(draft.text)
      if (answer.text !== null) {
        if (answer.text !== draft.text) onText(answer.text)
      } else {
        setEvidence('problems')
        setNotice({ tone: 'warn', title: 'A specification with syntax errors cannot be formatted', body: 'Fix the errors in Problems first.' })
      }
    } catch (error) {
      setNotice({
        tone: 'danger',
        title: 'The specification was not formatted',
        body: error instanceof DcApiError ? (error.serverMessage ?? error.message) : undefined,
      })
    } finally {
      setFormatting(false)
    }
  }

  const empty = !draft.text.trim()
  const checkChip =
    shownValidation.status === 'checking' ? (
      <Chip>validating</Chip>
    ) : shownValidation.status === 'invalid' ? (
      <Chip tone="danger">
        {errors} {errors === 1 ? 'error' : 'errors'}
      </Chip>
    ) : shownValidation.status === 'valid-with-warnings' ? (
      <Chip tone="warn">
        {warnings} {warnings === 1 ? 'warning' : 'warnings'}
      </Chip>
    ) : shownValidation.status === 'valid' ? (
      <Chip tone="ok">valid</Chip>
    ) : shownValidation.status === 'error' ? (
      <Chip tone="danger">not validated</Chip>
    ) : null

  return (
    // the columns follow the width the workbench has, which the assistant's drawer takes from, not the window's
    <div className="@container flex h-full min-h-0 flex-col">
      <header className="flex min-h-12 flex-wrap items-center gap-x-3 gap-y-2 border-b border-line bg-surface px-3 py-1.5">
        <Link
          to="/"
          aria-label="Back to the ways to start"
          className="rounded-md p-1 text-ink-faint hover:bg-sunken hover:text-ink"
        >
          <ChevronLeft className="h-4 w-4" aria-hidden="true" />
        </Link>
        <div className="min-w-0">
          <h1 className="truncate text-[0.9375rem] font-semibold leading-tight text-ink">
            {parsed.specificationId ?? draft.label}
          </h1>
          <div className="truncate text-xs text-ink-faint">
            {draft.stored ? (
              <span className="font-mono">{draft.stored.name}.dc</span>
            ) : (
              'not stored on the server yet'
            )}
            {parsed.topic ? (
              <>
                {' · topic '}
                <span className="font-mono">{parsed.topic}</span>
              </>
            ) : null}
          </div>
        </div>
        <div className="flex items-center gap-1.5">
          {checkChip}
          {empty ? null : dirty ? <Chip tone="warn">not saved</Chip> : <Chip tone="ok">saved</Chip>}
        </div>
        <div className="ml-auto flex flex-wrap items-center gap-1.5">
          {aiAvailable ? (
            <Button type="button" variant="ghost" size="sm" onClick={() => aiStore.setOpen(true)}>
              <Sparkles className="h-4 w-4 text-teal" aria-hidden="true" />
              Ask the assistant
            </Button>
          ) : null}
          <Button type="button" variant="ghost" size="sm" disabled={empty || formatting} onClick={() => void onFormat()}>
            <AlignLeft className="h-4 w-4" aria-hidden="true" />
            Format
          </Button>
          <Button
            type="button"
            variant="ghost"
            size="sm"
            disabled={empty}
            onClick={() => download(draft.stored?.name ?? storedNameOf(parsed.specificationId, draft.label), draft.text)}
          >
            <Download className="h-4 w-4" aria-hidden="true" />
            Download
          </Button>
          <Button type="button" size="sm" disabled={empty || saving || (!dirty && draft.stored !== null)} onClick={onSave}>
            {saving ? <Loader2 className="h-4 w-4 animate-spin" aria-hidden="true" /> : <Save className="h-4 w-4" aria-hidden="true" />}
            Save
          </Button>
        </div>
      </header>

      {notice ? (
        <div className="border-b border-line px-3 py-2">
          <Notice tone={notice.tone} title={notice.title}>
            {notice.body}
          </Notice>
        </div>
      ) : null}
      {draft.resumeNotice ? (
        <div className="border-b border-line bg-sunken px-4 py-2 text-sm text-ink-muted" role="status">
          {draft.resumeNotice}
        </div>
      ) : null}

      <div className="grid min-h-0 flex-1 grid-cols-1 overflow-y-auto @3xl:grid-cols-[16rem_minmax(0,1fr)] @3xl:overflow-hidden @5xl:grid-cols-[17rem_minmax(0,1fr)_minmax(22rem,30rem)]">
        <aside
          aria-label={guide ? 'Steps' : 'Outline'}
          className="min-h-0 border-b border-line bg-sunken @3xl:overflow-y-auto @3xl:border-b-0 @3xl:border-r"
        >
          {guide ? (
            <GuideSteps
              guide={guide}
              stepId={step?.id ?? ''}
              onStep={onStep}
              onChange={(name, value) => onForm({ [name]: value })}
              onReattach={reattach}
            />
          ) : (
            <Outline parsed={parsed} onJump={(line) => editorRef.current?.revealPosition(line, 1)} />
          )}
        </aside>

        <section aria-label="Specification" className="h-[26rem] min-h-0 min-w-0 bg-card @3xl:h-auto">
          <SpecEditor
            ref={editorRef}
            value={draft.text}
            onChange={onText}
            diagnostics={diagnostics}
            forcePlainMode={forcePlainEditor}
            fill
          />
        </section>

        <aside
          aria-label="Evidence"
          className="flex min-h-0 flex-col border-t border-line bg-background @3xl:col-span-2 @3xl:max-h-[45vh] @5xl:col-span-1 @5xl:max-h-none @5xl:border-l @5xl:border-t-0"
        >
          <div role="tablist" aria-label="Evidence" className="flex shrink-0 border-b border-line bg-surface px-2">
            {EVIDENCE.map((tab) => (
              <button
                key={tab.id}
                type="button"
                role="tab"
                id={`evidence-tab-${tab.id}`}
                aria-selected={evidence === tab.id}
                aria-controls="evidence-panel"
                title={tab.what}
                onClick={() => setEvidence(tab.id)}
                className={cn(
                  '-mb-px flex items-center gap-1.5 border-b-2 px-2.5 py-2 text-sm',
                  evidence === tab.id
                    ? 'border-teal font-medium text-ink'
                    : 'border-transparent text-ink-muted hover:text-ink',
                )}
              >
                {tab.label}
                {tab.id === 'problems' && diagnostics.length > 0 ? (
                  <span
                    className={cn(
                      'num rounded-sm px-1 font-mono text-[0.6875rem]',
                      errors > 0 ? 'bg-danger-wash text-danger' : 'bg-warn-wash text-warn',
                    )}
                  >
                    {diagnostics.length}
                  </span>
                ) : null}
                {tab.id === 'sample' && draft.savedAnswers.length > 0 ? (
                  <span className="num rounded-sm bg-sunken px-1 font-mono text-[0.6875rem] text-ink-muted">
                    {draft.savedAnswers.length}
                  </span>
                ) : null}
              </button>
            ))}
          </div>
          <div
            id="evidence-panel"
            role="tabpanel"
            aria-labelledby={`evidence-tab-${evidence}`}
            className="min-h-0 flex-1 overflow-y-auto p-3"
          >
            {evidence === 'problems' ? (
              <DiagnosticsPanel
                state={shownValidation}
                onJump={(line, column) => editorRef.current?.revealPosition(line, column)}
                panelRef={problemsRef}
                onFixWithAi={
                  aiAvailable && shownValidation.status === 'invalid'
                    ? () =>
                        aiStore.openWithPrompt({
                          prompt:
                            'Fix the validation diagnostics in my current specification, validate it with dc, and propose the corrected diff.',
                        })
                    : undefined
                }
              />
            ) : null}
            {evidence === 'sample' ? (
              <SamplePanel
                text={draft.text}
                parsed={parsed}
                functionId={draft.defaultFunction}
                samples={draft.savedAnswers}
                guide={guide}
                step={step}
                onChoose={onForm}
                onTryPage={() => setEvidence('page')}
              />
            ) : null}
            {evidence === 'page' ? (
              <DryRunPanel
                text={draft.text}
                parsed={parsed}
                savedAnswers={draft.savedAnswers}
                defaultFunction={draft.defaultFunction}
                defaultArguments={draft.defaultArguments}
              />
            ) : null}
            {evidence === 'run' ? (
              <StartTaskPanel
                text={draft.text}
                parsed={parsed}
                initialSettings={draft.settings}
                resumeNotice={null}
                onDiagnosticsFromStart={(found) => {
                  setValidation({ status: 'invalid', diagnostics: found })
                  setEvidence('problems')
                }}
                onFocusProblems={() => {
                  setEvidence('problems')
                  problemsRef.current?.focus()
                }}
              />
            ) : null}
          </div>
        </aside>
      </div>

      <Dialog open={saveOpen} onOpenChange={setSaveOpen}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>Save on the server</DialogTitle>
            <DialogDescription>
              The specification is stored under this name. Everyone who uses this server can open, run and change it.
            </DialogDescription>
          </DialogHeader>
          <form
            onSubmit={(event) => {
              event.preventDefault()
              if (STORED_NAME.test(saveName) && !saveName.endsWith('.')) void store(saveName)
            }}
          >
            <Label htmlFor="stored-name" className="mb-1 block">
              Name
            </Label>
            <Input
              id="stored-name"
              value={saveName}
              autoFocus
              spellCheck={false}
              onChange={(event) => setSaveName(event.target.value)}
              className="font-mono"
              aria-describedby="stored-name-rule"
            />
            <p id="stored-name-rule" className="mt-1 text-xs text-ink-faint">
              Letters, digits, dots, hyphens and underscores, at most 100.
            </p>
            {takenName !== null && takenName === saveName ? (
              <p role="alert" className="mt-2 text-sm">
                A specification is already stored under this name. Choose another name, or replace it.
              </p>
            ) : null}
            <DialogFooter className="mt-4">
              <Button type="button" variant="outline" onClick={() => setSaveOpen(false)}>
                Cancel
              </Button>
              {takenName !== null && takenName === saveName ? (
                <Button type="button" variant="outline" disabled={saving} onClick={() => void store(saveName, true)}>
                  Replace
                </Button>
              ) : null}
              <Button type="submit" disabled={saving || !STORED_NAME.test(saveName) || saveName.endsWith('.')}>
                Save
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>

    </div>
  )
}
