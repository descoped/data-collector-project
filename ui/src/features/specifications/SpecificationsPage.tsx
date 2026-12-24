import * as React from 'react'
import { Link, useNavigate } from '@tanstack/react-router'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { Download, PenLine, Play, Trash2 } from 'lucide-react'
import { deleteStoredSpecification } from '@/api/endpoints'
import { queryKeys, storedSpecificationQueryOptions, storedSpecificationsQueryOptions } from '@/api/queries'
import { DcApiError, type StoredSpecification, type StoredSpecificationText } from '@/api/types'
import { Chip, ConfirmDialog, Notice, Page } from '@/components/shared'
import { Button } from '@/components/ui/button'
import { SpecEditor } from '@/features/editor/SpecEditor'
import { cn } from '@/lib/cn'
import { sessionStore } from '@/lib/session-store'
import { parseSpecification, type ParsedSpecification } from '@/lib/spec-parser'

function bytes(count: number): string {
  if (count < 1024) return `${count} B`
  return `${(count / 1024).toFixed(1)} KB`
}

function when(instant: string): string {
  const date = new Date(instant)
  return Number.isNaN(date.getTime()) ? '' : date.toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' })
}

function ways(parsed: ParsedSpecification): string[] {
  const found: string[] = []
  if (parsed.hasConnector) found.push('connector')
  if (parsed.hasJourney) found.push('journey')
  if (parsed.hasCrawl) found.push('crawl')
  if (parsed.hasFeed) found.push('pages')
  if (parsed.hasBulk) found.push('file')
  if (found.length === 0 && parsed.functions.length > 0) found.push('list')
  return found
}

function openInWorkbench(spec: StoredSpecificationText) {
  sessionStore.loadIntoEditor({
    text: spec.text,
    label: spec.name,
    stored: { name: spec.name, etag: spec.etag, text: spec.text },
  })
}

function List({ specs, selected }: { specs: StoredSpecification[]; selected: string | null }) {
  return (
    <ul className="flex flex-col">
      {specs.map((spec) => (
        <li key={spec.name} className="border-b border-line">
          <Link
            to="/specifications/$name"
            params={{ name: spec.name }}
            aria-current={spec.name === selected ? 'page' : undefined}
            className={cn(
              'block border-l-2 px-3 py-2',
              spec.name === selected ? 'border-teal bg-teal-wash' : 'border-transparent hover:bg-sunken',
            )}
          >
            <span className="block truncate font-mono text-[0.8125rem] text-ink">{spec.name}</span>
            <span className="num block text-xs text-ink-faint">
              {when(spec.modified)} · {bytes(spec.bytes)}
            </span>
          </Link>
        </li>
      ))}
    </ul>
  )
}

/** One stored specification, read as a document: what it collects, what it asks of whoever runs it, and its text. */
function Document({ name }: { name: string }) {
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const query = useQuery(storedSpecificationQueryOptions(name))
  const [confirming, setConfirming] = React.useState(false)
  const [problem, setProblem] = React.useState<string | null>(null)

  if (query.isLoading) {
    return <p className="p-6 text-ink-muted">Reading {name}…</p>
  }
  if (query.isError || !query.data) {
    return (
      <div className="p-6">
        <Notice tone="danger" title={`${name} could not be read`}>
          {query.error instanceof DcApiError ? (query.error.serverMessage ?? query.error.message) : null}
        </Notice>
      </div>
    )
  }

  const spec = query.data
  const parsed = parseSpecification(spec.text)
  const open = (to: '/author') => {
    openInWorkbench(spec)
    void navigate({ to })
  }
  const remove = async () => {
    try {
      await deleteStoredSpecification(name)
      await queryClient.invalidateQueries({ queryKey: queryKeys.storedSpecifications() })
      const draft = sessionStore.getEditorDraft()
      if (draft.stored?.name === name) sessionStore.setEditorDraft({ stored: null })
      void navigate({ to: '/specifications' })
    } catch (error) {
      setProblem(error instanceof DcApiError ? (error.serverMessage ?? error.message) : 'It was not deleted.')
    }
  }

  return (
    <div className="flex h-full min-h-0 flex-col">
      <div className="border-b border-line px-6 py-5">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div className="min-w-0">
            <div className="eyebrow">Specification</div>
            <h1 className="mt-1 truncate text-xl font-semibold tracking-tight">{parsed.specificationId ?? name}</h1>
            {parsed.title ? <p className="mt-1 max-w-[65ch] text-ink-muted">{parsed.title}</p> : null}
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <Button type="button" onClick={() => open('/author')}>
              <PenLine className="h-4 w-4" aria-hidden="true" />
              Open in the workbench
            </Button>
            <Button
              type="button"
              variant="outline"
              onClick={() => {
                openInWorkbench(spec)
                void navigate({ to: '/author', search: { show: 'run' } })
              }}
            >
              <Play className="h-4 w-4" aria-hidden="true" />
              Run
            </Button>
            <Button
              type="button"
              variant="ghost"
              size="icon"
              aria-label="Download"
              onClick={() => {
                const url = URL.createObjectURL(new Blob([spec.text], { type: 'text/plain;charset=utf-8' }))
                const anchor = document.createElement('a')
                anchor.href = url
                anchor.download = `${name}.dc`
                anchor.click()
                URL.revokeObjectURL(url)
              }}
            >
              <Download className="h-4 w-4" aria-hidden="true" />
            </Button>
            <Button type="button" variant="ghost" size="icon" aria-label="Delete" onClick={() => setConfirming(true)}>
              <Trash2 className="h-4 w-4" aria-hidden="true" />
            </Button>
          </div>
        </div>

        <dl className="mt-4 grid grid-cols-2 gap-x-8 gap-y-3 text-sm sm:grid-cols-4">
          <div>
            <dt className="eyebrow">Stored as</dt>
            <dd className="mt-0.5 truncate font-mono text-[0.8125rem]">{name}.dc</dd>
          </div>
          <div>
            <dt className="eyebrow">Topic</dt>
            <dd className="mt-0.5 truncate font-mono text-[0.8125rem]">
              {parsed.topic ? (
                <Link
                  to="/content/$topic"
                  params={{ topic: parsed.topic }}
                  className="text-accent-foreground underline-offset-2 hover:underline"
                >
                  {parsed.topic}
                </Link>
              ) : (
                '—'
              )}
            </dd>
          </div>
          <div>
            <dt className="eyebrow">Reads the source by</dt>
            <dd className="mt-0.5 flex flex-wrap gap-1">
              {ways(parsed).map((way) => (
                <Chip key={way} tone="teal">
                  {way}
                </Chip>
              ))}
              {ways(parsed).length === 0 ? '—' : null}
            </dd>
          </div>
          <div>
            <dt className="eyebrow">Changed</dt>
            <dd className="num mt-0.5">{when(spec.modified)}</dd>
          </div>
        </dl>

        {parsed.functions.length > 0 || parsed.parameters.length > 0 ? (
          <div className="mt-4 grid grid-cols-1 gap-x-8 gap-y-3 text-sm sm:grid-cols-2">
            <div>
              <div className="eyebrow">Functions</div>
              <ul className="mt-0.5">
                {parsed.functions.map((fn) => (
                  <li key={`${fn.id}-${fn.line}`} className="flex gap-2 font-mono text-[0.8125rem]">
                    <span className="w-14 shrink-0 text-accent-foreground">{fn.kind}</span>
                    <span>
                      {fn.id}
                      {fn.params.length > 0 ? <span className="text-ink-faint">({fn.params.join(', ')})</span> : null}
                    </span>
                  </li>
                ))}
              </ul>
            </div>
            <div>
              <div className="eyebrow">Parameters a task may set</div>
              {parsed.parameters.length === 0 ? (
                <p className="mt-0.5 text-ink-muted">None.</p>
              ) : (
                <ul className="mt-0.5">
                  {parsed.parameters.map((parameter) => (
                    <li key={parameter.name} className="flex gap-2 font-mono text-[0.8125rem]">
                      <span>{parameter.name}</span>
                      <span className="min-w-0 truncate text-ink-faint">{parameter.defaultValue}</span>
                    </li>
                  ))}
                </ul>
              )}
            </div>
          </div>
        ) : null}
        {problem ? (
          <div className="mt-4">
            <Notice tone="danger" title="Not deleted">
              {problem}
            </Notice>
          </div>
        ) : null}
      </div>

      <div className="min-h-[20rem] flex-1 bg-card">
        <SpecEditor value={spec.text} onChange={() => {}} diagnostics={[]} ariaLabel={`Specification ${name}`} fill readOnly />
      </div>

      <ConfirmDialog
        open={confirming}
        onOpenChange={setConfirming}
        title={`Delete ${name}?`}
        description="The specification is removed from the server. A task that is running it continues, and the collected entries stay in its topic."
        confirmLabel="Delete"
        destructive
        onConfirm={() => void remove()}
      />
    </div>
  )
}

/** The specifications the server stores: the list, and the one chosen as a document. */
export function SpecificationsPage({ name }: { name?: string }) {
  const list = useQuery({ ...storedSpecificationsQueryOptions(), retry: false })
  const specs = [...(list.data ?? [])].sort((a, b) => a.name.localeCompare(b.name))

  if (list.isError) {
    const missing = list.error instanceof DcApiError && list.error.kind === 'not-found'
    return (
      <Page area="Specifications" title="Stored specifications">
        <Notice tone={missing ? 'warn' : 'danger'} title={missing ? 'This server stores no specifications' : 'The list could not be read'}>
          {missing ? (
            <>
              Its operator sets <span className="font-mono">data.collector.specifications.directory</span> to a folder the server can write to. The image stores them in <span className="font-mono">/var/lib/dc/specifications</span>.
            </>
          ) : list.error instanceof DcApiError ? (
            (list.error.serverMessage ?? list.error.message)
          ) : null}
        </Notice>
      </Page>
    )
  }

  if (!list.isLoading && specs.length === 0) {
    return (
      <Page
        area="Specifications"
        title="Stored specifications"
        lede="A specification saved in the workbench is stored on the server, where everyone who uses it can open, run and change it."
      >
        <Notice title="Nothing is stored yet">
          <Link to="/" className="text-accent-foreground underline underline-offset-2">
            Write a specification
          </Link>{' '}
          and save it.
        </Notice>
      </Page>
    )
  }

  return (
    <div className="grid h-full min-h-0 grid-cols-1 lg:grid-cols-[18rem_minmax(0,1fr)]">
      <nav
        aria-label="Stored specifications"
        className={cn('min-h-0 border-line bg-surface lg:overflow-y-auto lg:border-r', name ? 'hidden lg:block' : '')}
      >
        <div className="flex items-baseline justify-between border-b border-line px-3 py-3">
          <h2 className="eyebrow">Specifications</h2>
          <span className="num text-xs text-ink-faint">{specs.length}</span>
        </div>
        <List specs={specs} selected={name ?? null} />
      </nav>
      <section className="min-h-0 min-w-0 lg:overflow-y-auto">
        {name ? (
          <Document key={name} name={name} />
        ) : (
          <div className="hidden p-8 text-ink-muted lg:block">Choose a specification to read it.</div>
        )}
      </section>
    </div>
  )
}
