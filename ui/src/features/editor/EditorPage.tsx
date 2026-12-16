import * as React from 'react'
import { BookOpen, CheckCheck, Download, FolderHeart, Layers, Sparkles } from 'lucide-react'
import { formatSpecification, validateSpecification } from '@/api/endpoints'
import { DcApiError, type Diagnostic } from '@/api/types'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import { DryRunPanel } from '@/features/dry-run'
import { aiStore, uiWorkbenchBridge, useAiAvailability } from '@/features/ai-assistant'
import type { AcmeGalleryEntry } from '@/generated/acme-gallery'
import { sessionStore, type EditorDraftState, type SessionSavedSpec } from '@/lib/session-store'
import { parseSpecification } from '@/lib/spec-parser'
import { AcmeGalleryDialog } from './AcmeGalleryDialog'
import { DiagnosticsPanel, type ValidationViewState } from './DiagnosticsPanel'
import { SessionLibraryDrawer } from './SessionLibraryDrawer'
import { SpecEditor, type SpecEditorHandle } from './SpecEditor'
import { StartTaskPanel } from './StartTaskPanel'
import { UsesPickerDialog } from './UsesPickerDialog'
import { downloadSpecificationFile, insertOrUpdateUses } from './uses-helper'

export interface EditorPageProps {
  /** Overrideable validation debounce in milliseconds (default 1000 ms, FR-18). */
  validationDebounceMs?: number
  /** Force textarea mode in tests if desired. */
  forcePlainEditor?: boolean
  /**
   * Optional flag to expose the Format button for backend item 5 / mocked 404 testing (FR-23).
   * Absent by default until the server supports POST /specifications/format.
   */
  showFormatButton?: boolean
}

export function EditorPage({
  validationDebounceMs = 1_000,
  forcePlainEditor,
  showFormatButton = false,
}: EditorPageProps = {}) {
  const [draft, setDraft] = React.useState<EditorDraftState>(() => sessionStore.getEditorDraft())
  const [galleryOpen, setGalleryOpen] = React.useState(false)
  const [libraryOpen, setLibraryOpen] = React.useState(false)
  const [usesPickerOpen, setUsesPickerOpen] = React.useState(false)
  const [activeTab, setActiveTab] = React.useState<'start' | 'dry-run'>('start')
  const [validationState, setValidationState] = React.useState<ValidationViewState>({ status: 'idle' })
  const [formatAbsentMessage, setFormatAbsentMessage] = React.useState<string | null>(null)
  const [formatBusy, setFormatBusy] = React.useState(false)

  const editorRef = React.useRef<SpecEditorHandle | null>(null)
  const problemsRef = React.useRef<HTMLDivElement | null>(null)
  const validateAbortRef = React.useRef<AbortController | null>(null)

  React.useEffect(() => {
    return sessionStore.subscribe(() => {
      setDraft(sessionStore.getEditorDraft())
    })
  }, [])

  const parsed = React.useMemo(() => parseSpecification(draft.text), [draft.text])

  const runValidation = React.useCallback(async (specText: string) => {
    validateAbortRef.current?.abort()
    if (!specText.trim()) {
      setValidationState({ status: 'idle' })
      return
    }

    const controller = new AbortController()
    validateAbortRef.current = controller
    setValidationState({ status: 'checking' })

    try {
      const res = await validateSpecification(specText, undefined, controller.signal)
      if (controller.signal.aborted) return
      const diagnostics = res.diagnostics ?? []
      if (!res.valid) {
        setValidationState({ status: 'invalid', diagnostics })
      } else if (diagnostics.length > 0) {
        setValidationState({ status: 'valid-with-warnings', diagnostics })
      } else {
        setValidationState({ status: 'valid', diagnostics })
      }
    } catch (error) {
      if (error instanceof DOMException && error.name === 'AbortError') return
      if (error instanceof DcApiError) {
        if (error.kind === 'diagnostics' && error.diagnostics.length > 0) {
          setValidationState({ status: 'invalid', diagnostics: error.diagnostics })
          return
        }
        setValidationState({ status: 'error', message: error.serverMessage ?? error.message })
        return
      }
      setValidationState({
        status: 'error',
        message: 'Could not reach the server to check the specification.',
      })
    }
  }, [])

  // FR-18: Live debounced (1 s) validation while typing
  React.useEffect(() => {
    if (!draft.text.trim()) {
      validateAbortRef.current?.abort()
      return
    }
    const timer = window.setTimeout(() => {
      void runValidation(draft.text)
    }, validationDebounceMs)
    return () => {
      window.clearTimeout(timer)
    }
  }, [draft.text, validationDebounceMs, runValidation])

  React.useEffect(() => {
    return () => {
      validateAbortRef.current?.abort()
    }
  }, [])

  const effectiveValidationState: ValidationViewState = React.useMemo(
    () => (!draft.text.trim() ? { status: 'idle' } : validationState),
    [draft.text, validationState],
  )

  const currentDiagnostics: Diagnostic[] = React.useMemo(
    () =>
      effectiveValidationState.status === 'valid' ||
      effectiveValidationState.status === 'valid-with-warnings' ||
      effectiveValidationState.status === 'invalid'
        ? effectiveValidationState.diagnostics
        : [],
    [effectiveValidationState],
  )

  const { available: aiAvailable } = useAiAvailability()

  React.useEffect(() => {
    aiStore.setEditorDiagnostics(currentDiagnostics)
  }, [currentDiagnostics])

  const activeTabRef = React.useRef<'start' | 'dry-run'>(activeTab)

  React.useEffect(() => {
    activeTabRef.current = activeTab
  }, [activeTab])

  React.useEffect(() => {
    const apply = (nextSpec: string) => {
      if (editorRef.current) {
        editorRef.current.applyEdit(nextSpec)
      } else {
        sessionStore.setEditorDraft({ text: nextSpec })
      }
    }
    aiStore.registerApplyEditHandler(apply)
    const unregisterBridge = uiWorkbenchBridge.registerEditor({
      applyEdit: apply,
      revealPosition: (line, column = 1) => {
        editorRef.current?.revealPosition(line, column)
      },
      getSelectionInfo: () => editorRef.current?.getSelectionInfo() ?? null,
      setActiveTab: (tab) => setActiveTab(tab),
      getActiveTab: () => activeTabRef.current,
      triggerValidate: (specText) => {
        void runValidation(specText)
      },
    })
    return () => {
      aiStore.registerApplyEditHandler(null)
      unregisterBridge()
    }
  }, [runValidation])

  const handleTextChange = (nextText: string) => {
    sessionStore.setEditorDraft({ text: nextText })
  }

  const handleSelectGalleryEntry = (entry: AcmeGalleryEntry) => {
    sessionStore.loadIntoEditor({
      text: entry.text,
      label: entry.id,
      resumeNotice: null,
      settings: {},
      defaultFunction: entry.defaultFunction,
      defaultArguments: entry.defaultArguments,
      savedAnswers: entry.savedAnswers,
    })
  }

  const handleOpenSavedSpec = (spec: SessionSavedSpec) => {
    sessionStore.loadIntoEditor({
      text: spec.text,
      label: spec.name,
      resumeNotice: null,
      settings: {},
      defaultFunction: null,
      defaultArguments: {},
      savedAnswers: [],
    })
  }

  const handleAddFeature = (feature: string, version: string) => {
    const updated = insertOrUpdateUses(draft.text, feature, version)
    sessionStore.setEditorDraft({ text: updated })
  }

  const handleJumpToDiagnostic = (line: number, column: number) => {
    editorRef.current?.revealPosition(line, column)
  }

  const handleFormat = async () => {
    if (!draft.text.trim()) return
    setFormatBusy(true)
    setFormatAbsentMessage(null)
    try {
      const formatted = await formatSpecification(draft.text)
      if (formatted?.specification) {
        sessionStore.setEditorDraft({ text: formatted.specification })
      }
    } catch (error) {
      if (error instanceof DcApiError && error.kind === 'not-found') {
        setFormatAbsentMessage(
          'This server does not expose POST /specifications/format yet. Formatting is unavailable.',
        )
      } else if (error instanceof DcApiError) {
        setFormatAbsentMessage(error.serverMessage ?? error.message)
      } else {
        setFormatAbsentMessage('Could not format specification.')
      }
    } finally {
      setFormatBusy(false)
    }
  }

  const suggestedName = parsed.specificationId || draft.label || 'specification'

  return (
    <div className="space-y-4 min-w-0">
      {/* Page header & authoring toolbar */}
      <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
        <div className="min-w-0 space-y-1">
          <div className="flex flex-wrap items-center gap-2">
            <h1 className="text-2xl font-bold tracking-tight">Specification editor</h1>
            {parsed.specificationId ? (
              <Badge variant="secondary" className="font-mono">
                {parsed.specificationId}
              </Badge>
            ) : null}
          </div>
          <p className="text-sm text-muted-foreground">
            Write, check, dry-run, and start dc specifications. Text stays in memory for this tab only.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <Button type="button" variant="outline" size="sm" onClick={() => setGalleryOpen(true)}>
            <BookOpen className="h-4 w-4" aria-hidden="true" />
            <span>Acme gallery</span>
          </Button>
          <Button type="button" variant="outline" size="sm" onClick={() => setUsesPickerOpen(true)}>
            <Layers className="h-4 w-4" aria-hidden="true" />
            <span>Uses picker</span>
          </Button>
          <Button type="button" variant="outline" size="sm" onClick={() => setLibraryOpen(true)}>
            <FolderHeart className="h-4 w-4" aria-hidden="true" />
            <span>Session library</span>
          </Button>
          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={!draft.text.trim()}
            onClick={() => downloadSpecificationFile(suggestedName, draft.text)}
          >
            <Download className="h-4 w-4" aria-hidden="true" />
            <span>Download .dc</span>
          </Button>
          {showFormatButton ? (
            <Button
              type="button"
              variant="outline"
              size="sm"
              disabled={formatBusy || !draft.text.trim()}
              onClick={() => void handleFormat()}
            >
              <Sparkles className="h-4 w-4" aria-hidden="true" />
              <span>Format</span>
            </Button>
          ) : null}
          <Button
            type="button"
            size="sm"
            disabled={!draft.text.trim() || validationState.status === 'checking'}
            onClick={() => void runValidation(draft.text)}
          >
            <CheckCheck className="h-4 w-4" aria-hidden="true" />
            <span>Check</span>
          </Button>
        </div>
      </div>

      {formatAbsentMessage ? (
        <div
          role="status"
          className="rounded-md border border-border bg-muted/60 px-3 py-2 text-xs text-muted-foreground"
        >
          {formatAbsentMessage}
        </div>
      ) : null}

      {/* Main responsive split: Editor + Diagnostics on left, Start / Dry run on right */}
      <div className="grid min-w-0 grid-cols-1 gap-4 lg:grid-cols-[minmax(0,1fr)_24rem] xl:grid-cols-[minmax(0,1fr)_27rem]">
        <div className="min-w-0 space-y-4">
          <div className="space-y-1.5">
            <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-muted-foreground">
              <span className="truncate font-medium text-foreground">{draft.label}</span>
              <div className="flex flex-wrap items-center gap-2">
                {parsed.topic ? (
                  <span className="font-mono">topic: {parsed.topic}</span>
                ) : null}
                {parsed.uses.length > 0 ? (
                  <span className="font-mono">
                    uses: {parsed.uses.map((u) => `${u.feature} ${u.version}`).join(', ')}
                  </span>
                ) : null}
              </div>
            </div>

            <SpecEditor
              ref={editorRef}
              value={draft.text}
              onChange={handleTextChange}
              diagnostics={currentDiagnostics}
              forcePlainMode={forcePlainEditor}
            />
          </div>

          <DiagnosticsPanel
            state={effectiveValidationState}
            onJump={handleJumpToDiagnostic}
            panelRef={problemsRef}
            onFixWithAi={
              aiAvailable
                ? () =>
                    aiStore.openWithPrompt({
                      prompt:
                        'Fix the validation diagnostics in my current specification, validate it with dc, and propose the corrected diff.',
                    })
                : undefined
            }
          />
        </div>

        <aside aria-label="Task actions" className="min-w-0">
          <div className="rounded-lg border border-border bg-card p-4">
            <Tabs
              value={activeTab}
              onValueChange={(next) => setActiveTab(next as 'start' | 'dry-run')}
            >
              <TabsList className="grid w-full grid-cols-2">
                <TabsTrigger value="start">Start task</TabsTrigger>
                <TabsTrigger value="dry-run">Dry run</TabsTrigger>
              </TabsList>

              <TabsContent value="start">
                <StartTaskPanel
                  text={draft.text}
                  parsed={parsed}
                  initialSettings={draft.settings}
                  resumeNotice={draft.resumeNotice}
                  onDiagnosticsFromStart={(diagnostics) =>
                    setValidationState({ status: 'invalid', diagnostics })
                  }
                  onFocusProblems={() => {
                    problemsRef.current?.focus()
                    problemsRef.current?.scrollIntoView({ behavior: 'smooth', block: 'nearest' })
                  }}
                />
              </TabsContent>

              <TabsContent value="dry-run">
                <DryRunPanel
                  text={draft.text}
                  parsed={parsed}
                  savedAnswers={draft.savedAnswers}
                  defaultFunction={draft.defaultFunction}
                  defaultArguments={draft.defaultArguments}
                />
              </TabsContent>
            </Tabs>
          </div>
        </aside>
      </div>

      {/* Modals & Drawers */}
      <AcmeGalleryDialog
        open={galleryOpen}
        onOpenChange={setGalleryOpen}
        onSelect={handleSelectGalleryEntry}
      />

      <UsesPickerDialog
        open={usesPickerOpen}
        onOpenChange={setUsesPickerOpen}
        currentUses={parsed.uses}
        onAddFeature={handleAddFeature}
      />

      <SessionLibraryDrawer
        open={libraryOpen}
        onOpenChange={setLibraryOpen}
        currentText={draft.text}
        suggestedName={suggestedName}
        onOpenSpec={handleOpenSavedSpec}
      />
    </div>
  )
}
