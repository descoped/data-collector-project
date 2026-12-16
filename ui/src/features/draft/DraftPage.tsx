import * as React from 'react'
import { Link, useNavigate } from '@tanstack/react-router'
import {
  AlertTriangle,
  ArrowRight,
  FileCode2,
  FilePlus2,
  Info,
  Sparkles,
  Terminal,
  Upload,
} from 'lucide-react'
import { uploadAiDoc } from '@/api/ai-client'
import { draftSpecification } from '@/api/endpoints'
import { DcApiError, type DraftResponse } from '@/api/types'
import { CodeBlock } from '@/components/shared/CodeBlock'
import { StatePanel } from '@/components/shared/StatePanel'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { Label } from '@/components/ui/label'
import { aiStore, useAiAvailability } from '@/features/ai-assistant'
import { ACME_DRAFT_DOCUMENTS, type AcmeDraftDocument } from '@/generated/acme-gallery'
import { sessionStore } from '@/lib/session-store'

const MAX_DRAFT_BYTES = 64 * 1024 * 1024

interface LoadedDocument {
  filename: string
  text: string
  sizeBytes: number
  acmeSampleFile?: string
}

type DraftState =
  | { kind: 'idle' }
  | { kind: 'loading' }
  | { kind: 'absent'; serverMessage: string | null }
  | { kind: 'ready'; response: DraftResponse; selectedResource: string | null }
  | { kind: 'error'; message: string }

function formatSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KiB`
  return `${(bytes / (1024 * 1024)).toFixed(2)} MiB`
}

export function DraftPage() {
  const navigate = useNavigate()
  const { available: aiAvailable } = useAiAvailability()
  const [loadedDoc, setLoadedDoc] = React.useState<LoadedDocument | null>(null)
  const [draftState, setDraftState] = React.useState<DraftState>({ kind: 'idle' })
  const [aiDrafting, setAiDrafting] = React.useState(false)

  const handleDraftWithAi = async () => {
    if (!loadedDoc) return
    setAiDrafting(true)
    try {
      const meta = await uploadAiDoc(loadedDoc.filename, loadedDoc.text)
      aiStore.addAttachedDoc(meta)
      aiStore.openWithPrompt({
        prompt: `Inspect my attached API document (${loadedDoc.filename}), list the main collectible resources, and generate a validated dc specification with pagination and stable keys.`,
        contextOverride: { docIds: [meta.docId] },
      })
    } finally {
      setAiDrafting(false)
    }
  }

  const requestDraft = async (doc: LoadedDocument, resource?: string) => {
    setDraftState({ kind: 'loading' })
    try {
      const response = await draftSpecification({
        document: doc.text,
        filename: doc.filename,
        ...(resource ? { resource } : {}),
      })
      setDraftState({
        kind: 'ready',
        response,
        selectedResource: resource ?? null,
      })
    } catch (error) {
      if (error instanceof DcApiError) {
        if (error.kind === 'not-found') {
          setDraftState({
            kind: 'absent',
            serverMessage: error.serverMessage,
          })
          return
        }
        // FR-24: show the reader's words, never the uploaded document.
        setDraftState({
          kind: 'error',
          message: error.serverMessage ?? error.message,
        })
        return
      }
      setDraftState({
        kind: 'error',
        message: 'Could not reach the server to draft from this document.',
      })
    }
  }

  const handleFileChange = async (event: React.ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0]
    event.target.value = ''
    if (!file) return

    if (file.size > MAX_DRAFT_BYTES) {
      setLoadedDoc(null)
      setDraftState({
        kind: 'error',
        message: 'The document is larger than the 64 MiB limit.',
      })
      return
    }

    const text = await file.text()
    const doc: LoadedDocument = {
      filename: file.name,
      text,
      sizeBytes: file.size,
    }
    setLoadedDoc(doc)
    await requestDraft(doc)
  }

  const handleLoadAcmeSample = async (sample: AcmeDraftDocument) => {
    const sizeBytes = new TextEncoder().encode(sample.text).length
    const doc: LoadedDocument = {
      filename: sample.file,
      text: sample.text,
      sizeBytes,
      acmeSampleFile: `examples/compose/acme/${sample.file}`,
    }
    setLoadedDoc(doc)
    await requestDraft(doc)
  }

  const handleOpenInEditor = (specificationText: string) => {
    const label = loadedDoc?.filename
      ? `Draft (${loadedDoc.filename})`
      : 'Drafted specification'
    sessionStore.loadIntoEditor({
      text: specificationText,
      label,
      resumeNotice: null,
      settings: {},
      defaultFunction: null,
      defaultArguments: {},
      savedAnswers: [],
    })
    void navigate({ to: '/editor' })
  }

  const cliPath = loadedDoc?.acmeSampleFile ?? loadedDoc?.filename ?? 'examples/compose/acme/acme-openapi.yaml'

  return (
    <div className="space-y-4 min-w-0">
      <div className="space-y-1">
        <h1 className="text-2xl font-bold tracking-tight">Draft specification</h1>
        <p className="text-sm text-muted-foreground">
          Upload an OpenAPI (.yaml, .json) or OData $metadata (.xml) document, or try a bundled Acme document, to draft a specification via{' '}
          <code className="font-mono text-xs">POST /specifications/draft</code>.
        </p>
      </div>

      {/* Upload & Acme samples */}
      <Card>
        <CardHeader>
          <CardTitle className="text-base">Choose an API document</CardTitle>
          <CardDescription>
            The server chooses the reader by the document&apos;s first bytes and never fetches remote URLs. Maximum size is 64 MiB.
          </CardDescription>
        </CardHeader>
        <CardContent className="space-y-4">
          <div className="space-y-2">
            <Label htmlFor="draft-file-input">Upload OpenAPI or OData file</Label>
            <div className="flex flex-wrap items-center gap-3">
              <input
                id="draft-file-input"
                type="file"
                accept=".yaml,.yml,.json,.xml,application/json,application/xml,text/xml,application/yaml,text/yaml"
                onChange={(event) => void handleFileChange(event)}
                className="block w-full max-w-md cursor-pointer rounded-md border border-input bg-card px-3 py-2 text-sm text-foreground file:mr-3 file:rounded file:border-0 file:bg-secondary file:px-2.5 file:py-1 file:text-xs file:font-medium file:text-secondary-foreground"
              />
              {loadedDoc ? (
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  disabled={draftState.kind === 'loading'}
                  onClick={() => void requestDraft(loadedDoc)}
                >
                  <Upload className="h-4 w-4" aria-hidden="true" />
                  <span>Send again</span>
                </Button>
              ) : null}
            </div>
          </div>

          <div className="space-y-2 border-t border-border pt-3">
            <p className="text-xs font-semibold uppercase tracking-wide text-muted-foreground">
              Bundled Acme sample documents
            </p>
            <div className="flex flex-wrap gap-2">
              {ACME_DRAFT_DOCUMENTS.map((sample) => (
                <Button
                  key={sample.id}
                  type="button"
                  variant="outline"
                  size="sm"
                  disabled={draftState.kind === 'loading'}
                  onClick={() => void handleLoadAcmeSample(sample)}
                >
                  <FilePlus2 className="h-4 w-4" aria-hidden="true" />
                  <span>{sample.file}</span>
                </Button>
              ))}
            </div>
          </div>

          {loadedDoc ? (
            <div className="flex flex-wrap items-center gap-2 rounded-md border border-border bg-muted/40 px-3 py-2 text-xs">
              <FileCode2 className="h-4 w-4 shrink-0 text-primary" aria-hidden="true" />
              <span className="font-mono font-medium">{loadedDoc.filename}</span>
              <Badge variant="secondary">{formatSize(loadedDoc.sizeBytes)}</Badge>
            </div>
          ) : null}
        </CardContent>
      </Card>

      {/* States */}
      {draftState.kind === 'idle' ? (
        <StatePanel
          variant="empty"
          title="No document sent yet"
          description="Upload an OpenAPI or OData $metadata file above, or pick acme-openapi.yaml or acme-metadata.xml to try drafting."
        />
      ) : null}

      {draftState.kind === 'loading' ? (
        <StatePanel
          variant="loading"
          title="Drafting specification"
          description="Sending the document to POST /specifications/draft."
        />
      ) : null}

      {/* Clean 404 absent state (backend item 5, FR-24) */}
      {draftState.kind === 'absent' ? (
        <Card>
          <CardHeader>
            <div className="flex items-center gap-2">
              <Info className="h-5 w-5 shrink-0 text-primary" aria-hidden="true" />
              <CardTitle className="text-base">Drafting is not available on this server</CardTitle>
            </div>
            <CardDescription>
              This dc server returned 404 because it does not expose{' '}
              <code className="font-mono text-xs">POST /specifications/draft</code> yet. Nothing was faked.
            </CardDescription>
          </CardHeader>
          <CardContent className="space-y-3 text-sm">
            {draftState.serverMessage ? (
              <p className="text-muted-foreground">{draftState.serverMessage}</p>
            ) : null}
            <div className="space-y-1.5">
              <div className="flex items-center gap-1.5 text-xs font-semibold uppercase tracking-wide text-muted-foreground">
                <Terminal className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                <span>Draft locally with the CLI instead</span>
              </div>
              <CodeBlock text={`just draft ${cliPath}`} />
              <p className="text-xs text-muted-foreground">
                Run that command in your repository checkout, then paste the drafted text into the Editor.
              </p>
            </div>
            <div className="flex flex-wrap items-center gap-2">
              {aiAvailable && loadedDoc ? (
                <Button type="button" size="sm" disabled={aiDrafting} onClick={() => void handleDraftWithAi()}>
                  <Sparkles className="h-4 w-4" aria-hidden="true" />
                  <span>{aiDrafting ? 'Uploading...' : 'Draft with AI'}</span>
                </Button>
              ) : null}
              <Button asChild variant="outline" size="sm">
                <Link to="/editor">
                  <span>Open Specification editor</span>
                  <ArrowRight className="h-4 w-4" aria-hidden="true" />
                </Link>
              </Button>
            </div>
          </CardContent>
        </Card>
      ) : null}

      {draftState.kind === 'error' ? (
        <StatePanel
          variant="error"
          title="Could not draft specification"
          description={draftState.message}
        />
      ) : null}

      {/* Full 200 Draft response flow (FR-24) */}
      {draftState.kind === 'ready' ? (
        <div className="space-y-4">
          {draftState.response.reader ? (
            <div className="flex flex-wrap items-center gap-2 text-sm">
              <span className="text-muted-foreground">Reader chosen:</span>
              <Badge variant="info">{draftState.response.reader}</Badge>
            </div>
          ) : null}

          {/* Resources list */}
          {Array.isArray(draftState.response.resources) && draftState.response.resources.length > 0 ? (
            <Card>
              <CardHeader>
                <CardTitle className="text-base">
                  Resources ({draftState.response.resources.length})
                </CardTitle>
                <CardDescription>
                  Pick a resource to draft its specification.
                </CardDescription>
              </CardHeader>
              <CardContent>
                <ul className="grid grid-cols-1 gap-2 sm:grid-cols-2" aria-label="Draftable resources">
                  {draftState.response.resources.map((opt) => {
                    const isSelected = draftState.selectedResource === opt.resource
                    return (
                      <li key={opt.resource}>
                        <button
                          type="button"
                          onClick={() => {
                            if (loadedDoc) {
                              void requestDraft(loadedDoc, opt.resource)
                            }
                          }}
                          className={
                            isSelected
                              ? 'w-full cursor-pointer rounded-md border-2 border-primary bg-accent/50 p-3 text-left'
                              : 'w-full cursor-pointer rounded-md border border-border bg-background p-3 text-left hover:bg-muted'
                          }
                        >
                          <p className="font-mono text-sm font-semibold">{opt.resource}</p>
                          {opt.description ? (
                            <p className="mt-0.5 text-xs text-muted-foreground">{opt.description}</p>
                          ) : null}
                        </button>
                      </li>
                    )
                  })}
                </ul>
              </CardContent>
            </Card>
          ) : null}

          {/* Warnings */}
          {Array.isArray(draftState.response.warnings) && draftState.response.warnings.length > 0 ? (
            <Card>
              <CardHeader>
                <div className="flex items-center gap-2">
                  <AlertTriangle className="h-4 w-4 text-amber-700 dark:text-amber-300" aria-hidden="true" />
                  <CardTitle className="text-base">
                    Warnings ({draftState.response.warnings.length})
                  </CardTitle>
                </div>
              </CardHeader>
              <CardContent>
                <ul className="list-disc space-y-1 pl-5 text-sm text-foreground" aria-label="Draft warnings">
                  {draftState.response.warnings.map((warning, idx) => (
                    <li key={`${warning}-${idx}`}>{warning}</li>
                  ))}
                </ul>
              </CardContent>
            </Card>
          ) : null}

          {/* Notes */}
          {Array.isArray(draftState.response.notes) && draftState.response.notes.length > 0 ? (
            <Card>
              <CardHeader>
                <CardTitle className="text-base">
                  Notes ({draftState.response.notes.length})
                </CardTitle>
              </CardHeader>
              <CardContent>
                <ul className="space-y-1.5 text-sm" aria-label="Draft notes">
                  {draftState.response.notes.map((note, idx) => (
                    <li
                      key={`${note.line ?? 'note'}-${idx}`}
                      className="flex flex-wrap items-baseline gap-2 rounded border border-border px-3 py-2"
                    >
                      {note.line !== undefined ? (
                        <Badge variant="secondary" className="font-mono text-xs">
                          Line {note.line}
                        </Badge>
                      ) : null}
                      <span>{note.message}</span>
                    </li>
                  ))}
                </ul>
              </CardContent>
            </Card>
          ) : null}

          {/* Drafted specification preview + Open in editor */}
          {draftState.response.specification ? (
            <Card>
              <CardHeader className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
                <div>
                  <CardTitle className="text-base">Drafted specification</CardTitle>
                  <CardDescription>
                    Review the drafted text and open it in the editor to refine, dry-run, or run it.
                  </CardDescription>
                </div>
                <Button
                  type="button"
                  onClick={() => handleOpenInEditor(draftState.response.specification!)}
                >
                  <span>Open in editor</span>
                  <ArrowRight className="h-4 w-4" aria-hidden="true" />
                </Button>
              </CardHeader>
              <CardContent>
                <CodeBlock
                  text={draftState.response.specification}
                  maxHeightClass="max-h-96"
                />
              </CardContent>
            </Card>
          ) : null}

          {draftState.kind === 'ready' &&
          !draftState.response.specification &&
          (!draftState.response.resources || draftState.response.resources.length === 0) ? (
            <StatePanel
              variant="empty"
              title="No resources found"
              description="The server returned no draftable resources for this document."
            />
          ) : null}
        </div>
      ) : null}
    </div>
  )
}
