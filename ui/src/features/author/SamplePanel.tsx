import * as React from 'react'
import { Loader2, Radio } from 'lucide-react'
import { Chip, JsonTree, Notice, jqOf, relativeTo, type JsonPick, type JsonStep } from '@/components/shared'
import { Button } from '@/components/ui/button'
import { Textarea } from '@/components/ui/textarea'
import { cn } from '@/lib/cn'
import { sessionStore, type GuideState, type SampleAnswer } from '@/lib/session-store'
import type { SpecificationOutline } from '@/lib/outline'
import { fetchSample } from './fetch-sample'
import { GUIDES, type GuideStep } from './ways'

const MOST_TEXT = 40_000

function asJson(sample: SampleAnswer | undefined): unknown {
  if (!sample || sample.bodyBase64) return undefined
  const type = sample.contentType.toLowerCase()
  const looksJson = type.includes('json') || /^\s*[[{]/.test(sample.body)
  if (!looksJson) return undefined
  try {
    return JSON.parse(sample.body) as unknown
  } catch {
    return undefined
  }
}

function isPlain(value: unknown): boolean {
  return value === null || ['string', 'number', 'boolean'].includes(typeof value)
}

function pathOf(form: GuideState['form'], field: string): JsonStep[] | null {
  const raw = form[`${field}Path`]
  if (typeof raw !== 'string' || !raw) return null
  try {
    return JSON.parse(raw) as JsonStep[]
  } catch {
    return null
  }
}

/** The choices the tree offers for the step the author is on: each fills one field of the form with a query. */
function picksOf(
  guide: GuideState | null,
  step: GuideStep | undefined,
  onChoose: (changes: Record<string, string>) => void,
  onCopy: (query: string) => void,
): JsonPick[] {
  if (!guide || guide.detached || !step) {
    return [{ label: 'Copy jq', accepts: () => true, onPick: (path) => onCopy(jqOf(path)) }]
  }
  const itemsPath = pathOf(guide.form, 'itemsQuery')
  const picks: JsonPick[] = []
  for (const field of step.fields) {
    if (field.when && guide.form[field.when.field] !== field.when.is) continue
    if (field.pick === 'list') {
      picks.push({
        label: 'These are the entries',
        accepts: (value) => Array.isArray(value),
        onPick: (path) => {
          const each = [...path, { each: true } as JsonStep]
          onChoose({ [field.name]: jqOf(each), [`${field.name}Path`]: JSON.stringify(each) })
        },
      })
    }
    if (field.pick === 'item-value') {
      const within = (path: JsonStep[]): JsonStep[] | null => {
        if (itemsPath) return relativeTo(path, itemsPath)
        const first = path.findIndex((part) => 'each' in part)
        return first < 0 ? null : path.slice(first + 1)
      }
      picks.push({
        label: field.name === 'keyQuery' ? 'This is the unique key' : `Use for ${field.label.toLowerCase()}`,
        accepts: (value, path) => isPlain(value) && within(path) !== null,
        onPick: (path) => {
          const relative = within(path)
          if (relative) onChoose({ [field.name]: jqOf(relative) })
        },
      })
    }
    if (field.pick === 'page-value') {
      picks.push({
        label: 'This is the next page',
        accepts: (value, path) => isPlain(value) && !path.some((part) => 'each' in part),
        onPick: (path) => onChoose({ [field.name]: jqOf(path) }),
      })
    }
  }
  return picks
}

function marksOf(guide: GuideState | null): Array<{ path: JsonStep[]; label: string }> {
  if (!guide || guide.detached) return []
  const items = pathOf(guide.form, 'itemsQuery')
  return items ? [{ path: items, label: 'an entry' }] : []
}

/**
 * A real answer of the source: fetched with the one request the text starts with, or pasted. It is what the next
 * step is built on: the tree offers the choices of the step, and a page is tried against it without sending anything.
 */
export function SamplePanel({
  text,
  parsed,
  functionId,
  samples,
  guide,
  step,
  onChoose,
  onTryPage,
}: {
  text: string
  parsed: SpecificationOutline
  functionId: string | null
  samples: SampleAnswer[]
  guide: GuideState | null
  step: GuideStep | undefined
  onChoose: (changes: Record<string, string>) => void
  onTryPage: () => void
}) {
  const [selectedId, setSelectedId] = React.useState<string | null>(null)
  const [fetching, setFetching] = React.useState(false)
  const [problem, setProblem] = React.useState<string | null>(null)
  const [pasting, setPasting] = React.useState(false)
  const [pasted, setPasted] = React.useState('')
  const [copied, setCopied] = React.useState<string | null>(null)

  const sample = samples.find((candidate) => candidate.id === selectedId) ?? samples[0]
  const json = React.useMemo(() => asJson(sample), [sample])
  const target = functionId ?? parsed.functions[0]?.id ?? null
  const targetKind = parsed.functions.find((candidate) => candidate.id === target)?.kind
  // one response can be fetched for a request function, a feed or a page of a crawl; a journey and a connector take a run
  const fetchable = targetKind !== 'journey' && targetKind !== 'connector'
  // a request that is not a read: the operator is told before the click sends it
  const writes = targetKind === 'post' || targetKind === 'put' || targetKind === 'delete'
  const steps = guide ? (GUIDES[guide.way] ?? []) : []
  const hasPicks = Boolean(step?.fields.some((field) => field.pick))

  const fetchOne = async () => {
    if (!target) return
    setFetching(true)
    setProblem(null)
    try {
      const fetched = await fetchSample(target)
      if ('problem' in fetched) setProblem(fetched.problem)
      else setSelectedId(fetched.id)
    } finally {
      setFetching(false)
    }
  }

  const usePasted = () => {
    if (!pasted.trim()) return
    const id = `pasted-${Date.now()}`
    const looksJson = /^\s*[[{]/.test(pasted)
    const looksMarkup = /^\s*</.test(pasted)
    sessionStore.addSample({
      id,
      label: 'Pasted response',
      path: '',
      status: 200,
      contentType: looksJson ? 'application/json' : looksMarkup ? 'text/html' : 'text/plain',
      body: pasted,
    })
    setSelectedId(id)
    setPasted('')
    setPasting(false)
  }

  const picks = picksOf(guide, step, onChoose, (query) => {
    void navigator.clipboard?.writeText(query)
    setCopied(query)
  })

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center gap-2">
        {fetchable ? (
          <Button type="button" size="sm" disabled={!target || fetching || !text.trim()} onClick={() => void fetchOne()}>
            {fetching ? <Loader2 className="h-4 w-4 animate-spin" aria-hidden="true" /> : <Radio className="h-4 w-4" aria-hidden="true" />}
            Fetch one response
          </Button>
        ) : null}
        <Button type="button" size="sm" variant="outline" onClick={() => setPasting(!pasting)}>
          Paste a response
        </Button>
        {target && fetchable ? (
          <span className="text-xs text-ink-faint">
            {targetKind === 'crawl' ? (
              <>
                fetches robots.txt and the first page of{' '}
                <span className="font-mono text-ink-muted">{target}</span>, follows no link and stores nothing
              </>
            ) : (
              <>
                sends the {writes ? `${targetKind} ` : ''}request of{' '}
                <span className="font-mono text-ink-muted">{target}</span>, once, and stores nothing
              </>
            )}
            {writes ? <span className="text-warn">. A {targetKind} may change something at the source.</span> : null}
          </span>
        ) : null}
      </div>

      {!fetchable ? (
        <Notice title={`One response cannot be fetched for a ${targetKind}`}>
          A {targetKind} is more than one request. To see what it collects, start a task under Run with a small limit
          and read what it wrote under Content.
        </Notice>
      ) : null}

      {problem ? <Notice tone="danger" title="No sample">{problem}</Notice> : null}

      {pasting ? (
        <div className="flex flex-col gap-2">
          <Textarea
            aria-label="Response from the source"
            value={pasted}
            onChange={(event) => setPasted(event.target.value)}
            spellCheck={false}
            placeholder='{"orders": [{"id": 1001}], "nextPage": 2}'
            className="h-40 font-mono text-xs"
          />
          <div>
            <Button type="button" size="sm" variant="outline" disabled={!pasted.trim()} onClick={usePasted}>
              Use this response
            </Button>
          </div>
        </div>
      ) : null}

      {samples.length === 0 ? (
        <Notice title="No response from the source yet">
          Fetch or paste a response. You select the entries, their key and the next page in it, and dry run each
          page on it.
        </Notice>
      ) : (
        <>
          {samples.length > 1 ? (
            <div className="flex flex-wrap gap-1.5" role="tablist" aria-label="Samples">
              {samples.map((candidate) => (
                <button
                  key={candidate.id}
                  type="button"
                  role="tab"
                  aria-selected={candidate.id === sample?.id}
                  onClick={() => setSelectedId(candidate.id)}
                  className={cn(
                    'max-w-full truncate rounded-sm border px-2 py-0.5 text-xs',
                    candidate.id === sample?.id
                      ? 'border-teal bg-teal-wash text-accent-foreground'
                      : 'border-line text-ink-muted hover:bg-sunken',
                  )}
                >
                  {candidate.label}
                </button>
              ))}
            </div>
          ) : null}

          {sample ? (
            <div>
              <div className="mb-2 flex flex-wrap items-center gap-2">
                <Chip tone={sample.status >= 200 && sample.status < 300 ? 'ok' : 'warn'}>{sample.status}</Chip>
                <Chip>{sample.contentType}</Chip>
                <span className="num text-xs text-ink-faint">
                  {sample.bodyBase64 ? 'not text' : `${sample.body.length.toLocaleString()} characters`}
                </span>
                <button
                  type="button"
                  onClick={onTryPage}
                  className="ml-auto text-sm text-accent-foreground underline underline-offset-2"
                >
                  Dry run on this response
                </button>
              </div>

              {guide && !guide.detached && hasPicks && json !== undefined ? (
                <p className="mb-2 text-sm text-ink-muted">
                  Select a node in the response and choose what it is. The query is generated for you.
                </p>
              ) : null}
              {guide && !guide.detached && !hasPicks && steps.length > 0 && json !== undefined ? (
                <p className="mb-2 text-sm text-ink-faint">This step selects nothing in the response.</p>
              ) : null}
              {copied ? (
                <p className="mb-2 text-xs text-ink-faint">
                  Copied <span className="font-mono text-ink-muted">{copied}</span>
                </p>
              ) : null}

              <div className="rounded-md border border-line bg-surface px-2">
                {json !== undefined ? (
                  <JsonTree value={json} picks={picks} marked={marksOf(guide)} />
                ) : (
                  <pre className="max-h-[32rem] overflow-auto whitespace-pre-wrap break-words py-2 font-mono text-xs text-ink">
                    {sample.bodyBase64 ? 'The response is not text, so you cannot select nodes in it. You can still dry run a page on it.' : null}
                    {sample.body.slice(0, MOST_TEXT)}
                    {sample.body.length > MOST_TEXT ? '\n…' : ''}
                  </pre>
                )}
              </div>
            </div>
          ) : null}
        </>
      )}
    </div>
  )
}
