import * as React from 'react'
import { useNavigate } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import { FileUp, Loader2 } from 'lucide-react'
import { draftSpecification } from '@/api/endpoints'
import { draftReadersQueryOptions } from '@/api/queries'
import { DcApiError, type DraftResponse } from '@/api/types'
import { Notice, Page, Section } from '@/components/shared'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { sessionStore } from '@/lib/session-store'

const MOST_BYTES = 64 * 1024 * 1024

/**
 * A draft from the document of an API (OpenAPI, OData): the server reads the document, lists what it can collect,
 * and writes a text of the resources chosen with notes on what the document leaves open. Nothing the document names
 * is fetched.
 */
export function DraftFromDocument() {
  const navigate = useNavigate()
  const readers = useQuery({ ...draftReadersQueryOptions(), retry: false })
  const fileRef = React.useRef<HTMLInputElement | null>(null)
  const [document, setDocument] = React.useState<{ name: string; text: string } | null>(null)
  const [listing, setListing] = React.useState<DraftResponse | null>(null)
  const [chosen, setChosen] = React.useState<string[]>([])
  const [filter, setFilter] = React.useState('')
  const [service, setService] = React.useState('')
  const [busy, setBusy] = React.useState(false)
  const [problem, setProblem] = React.useState<string | null>(null)

  const explain = (error: unknown) =>
    setProblem(
      error instanceof DcApiError
        ? (error.serverMessage ?? error.message)
        : 'The document could not be parsed. Check that dc is reachable and try again.',
    )

  const read = async (file: File | undefined) => {
    if (!file) return
    setProblem(null)
    setListing(null)
    setChosen([])
    if (file.size > MOST_BYTES) {
      setProblem('The document is larger than 64 MiB, the maximum dc reads.')
      return
    }
    const text = await file.text()
    setDocument({ name: file.name, text })
    setBusy(true)
    try {
      setListing(await draftSpecification(text))
    } catch (error) {
      explain(error)
    } finally {
      setBusy(false)
    }
  }

  const draft = async () => {
    if (!document || !listing || chosen.length === 0) return
    setBusy(true)
    setProblem(null)
    try {
      const answer = await draftSpecification(document.text, {
        reader: listing.reader,
        resources: chosen,
        service: service.trim() || undefined,
      })
      if (!answer.text) {
        setProblem('The server returned no draft for these resources.')
        return
      }
      const warnings = answer.warnings ?? []
      sessionStore.loadIntoEditor({
        text: answer.text,
        label: document.name,
        resumeNotice:
          warnings.length > 0
            ? `A draft from ${document.name}. The document leaves ${warnings.length} ${warnings.length === 1 ? 'question' : 'questions'} open: read the notes in the specification before you run it.`
            : `A draft from ${document.name}. Verify it against the source before you run it.`,
      })
      void navigate({ to: '/author' })
    } catch (error) {
      explain(error)
    } finally {
      setBusy(false)
    }
  }

  const resources = (listing?.resources ?? []).filter((resource) =>
    resource.toLowerCase().includes(filter.trim().toLowerCase()),
  )

  return (
    <Page
      area="Author"
      title="Draft from an API document"
      lede="dc parses an API document and drafts a specification: the requests, the paging and the logins the document declares. What a document cannot declare, such as the order or how deletions appear, is left as a note for you to resolve."
    >
      {readers.isError ? (
        <Notice tone="warn" title="This server cannot draft from API documents">
          It has no API document reader installed.
        </Notice>
      ) : (
        <div className="flex flex-col gap-8">
          <Section
            title="1 · The document"
            aside={(readers.data ?? []).map((reader) => reader.title).join(' · ') || undefined}
          >
            <div className="flex flex-wrap items-center gap-3">
              <Button type="button" variant="outline" onClick={() => fileRef.current?.click()} disabled={busy}>
                <FileUp className="h-4 w-4" aria-hidden="true" />
                Choose a file
              </Button>
              <input
                ref={fileRef}
                type="file"
                accept=".json,.yaml,.yml,.xml,application/json,application/xml,text/yaml"
                className="sr-only"
                aria-label="API document"
                onChange={(event) => void read(event.target.files?.[0])}
              />
              {document ? (
                <span className="font-mono text-[0.8125rem] text-ink">
                  {document.name}
                  {listing ? <span className="text-ink-faint"> · read as {listing.reader}</span> : null}
                </span>
              ) : (
                <span className="text-ink-muted">An OpenAPI file (JSON or YAML) or an OData $metadata file. It stays on this server.</span>
              )}
              {busy ? <Loader2 className="h-4 w-4 animate-spin text-ink-faint" aria-hidden="true" /> : null}
            </div>
          </Section>

          {problem ? (
            <Notice tone="danger" title="No draft">
              {problem}
            </Notice>
          ) : null}

          {listing ? (
            <Section
              title="2 · What to collect"
              aside={`${chosen.length} of ${(listing.resources ?? []).length} chosen`}
            >
              <div className="mb-3 grid grid-cols-1 gap-3 sm:grid-cols-2">
                <div>
                  <Label htmlFor="resource-filter" className="mb-1 block text-sm font-normal">
                    Find a resource
                  </Label>
                  <Input id="resource-filter" value={filter} onChange={(event) => setFilter(event.target.value)} className="h-8" />
                </div>
                <div>
                  <Label htmlFor="draft-service" className="mb-1 block text-sm font-normal">
                    Service URL, if the document declares none
                  </Label>
                  <Input
                    id="draft-service"
                    value={service}
                    placeholder="https://api.example.com"
                    onChange={(event) => setService(event.target.value)}
                    className="h-8 font-mono text-[0.8125rem]"
                  />
                </div>
              </div>
              <ul className="max-h-[24rem] overflow-y-auto rounded-md border border-line bg-surface">
                {resources.map((resource) => {
                  const checked = chosen.includes(resource)
                  return (
                    <li key={resource} className="border-b border-line last:border-b-0">
                      <label className="flex cursor-pointer items-center gap-3 px-3 py-1.5 hover:bg-sunken">
                        <input
                          type="checkbox"
                          checked={checked}
                          onChange={() =>
                            setChosen(checked ? chosen.filter((name) => name !== resource) : [...chosen, resource])
                          }
                          className="accent-[var(--accent-strong)]"
                        />
                        <span className="font-mono text-[0.8125rem] text-ink">{resource}</span>
                      </label>
                    </li>
                  )
                })}
                {resources.length === 0 ? <li className="px-3 py-2 text-ink-muted">No resource matches.</li> : null}
              </ul>
              <div className="mt-4">
                <Button type="button" disabled={busy || chosen.length === 0} onClick={() => void draft()}>
                  Draft the specification
                </Button>
              </div>
            </Section>
          ) : null}
        </div>
      )}
    </Page>
  )
}
