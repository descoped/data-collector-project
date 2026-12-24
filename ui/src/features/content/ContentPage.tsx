import * as React from 'react'
import { Link } from '@tanstack/react-router'
import { useInfiniteQuery, useQuery } from '@tanstack/react-query'
import { Lock, Radio } from 'lucide-react'
import { getTopicMessages } from '@/api/endpoints'
import { healthQueryOptions, POLL_MS, topicHeadQueryOptions, topicsQueryOptions } from '@/api/queries'
import { DcApiError, type TopicMessage } from '@/api/types'
import { Chip, Notice, Page } from '@/components/shared'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { cn } from '@/lib/cn'
import { ContentView } from './ContentView'

const PAGE = 50

/** The topic list has a filter when it is longer than this. */
const FILTER_FROM = 10

/** A topic of dc's own records beside a topic of entries: `<topic>-pages`. */
function recordsOf(topic: string, all: string[]): string | null {
  const name = `${topic}-pages`
  return all.includes(name) ? name : null
}

function size(count: number): string {
  if (count < 1024) return `${count} B`
  if (count < 1024 * 1024) return `${(count / 1024).toFixed(1)} KB`
  return `${(count / 1024 / 1024).toFixed(1)} MB`
}

function clock(instant: string): string {
  const date = new Date(instant)
  return Number.isNaN(date.getTime()) ? '' : date.toLocaleTimeString(undefined, { hour12: false })
}

/** The topics of entries: a page topic is left out, since its topic of entries leads to it. */
function topicsOfEntries(topics: string[]): string[] {
  return topics.filter((topic) => !(topic.endsWith('-pages') && topics.includes(topic.slice(0, -6))))
}

/** The topics that contain the filter's text, those a task is writing to first. */
function matching(topics: string[], filter: string, running: Set<string>): string[] {
  const text = filter.trim().toLowerCase()
  const found = topics.filter((topic) => topic.toLowerCase().includes(text))
  return [...found.filter((topic) => running.has(topic)), ...found.filter((topic) => !running.has(topic))]
}

function Topics({ topics, selected, running }: { topics: string[]; selected: string | null; running: Set<string> }) {
  return (
    <ul className="flex flex-col">
      {topics.map((topic) => (
        <li key={topic} className="border-b border-line">
          <Link
            to="/content/$topic"
            params={{ topic }}
            aria-current={topic === selected || `${topic}-pages` === selected ? 'page' : undefined}
            className={cn(
              'flex items-center gap-2 border-l-2 px-3 py-2',
              topic === selected || `${topic}-pages` === selected
                ? 'border-teal bg-teal-wash'
                : 'border-transparent hover:bg-sunken',
            )}
          >
            <span className="min-w-0 truncate font-mono text-[0.8125rem] text-ink">{topic}</span>
            {running.has(topic) ? (
              <span className="ml-auto flex shrink-0 items-center gap-1 text-xs text-ok" title="A task is writing to it">
                <Radio className="h-3 w-3" aria-hidden="true" />
                live
              </span>
            ) : null}
          </Link>
        </li>
      ))}
    </ul>
  )
}

/**
 * The stream of one topic: its messages in the order they were published, each a position. New ones are read as they
 * arrive while the page follows the topic.
 */
function Stream({ topic, live }: { topic: string; live: boolean }) {
  const [chosen, setChosen] = React.useState<TopicMessage | null>(null)
  const [follow, setFollow] = React.useState(live)
  const [since, setSince] = React.useState('')
  const [origin, setOrigin] = React.useState<string | undefined>(undefined)

  const head = useQuery(topicHeadQueryOptions(topic, follow ? POLL_MS.topicFollow : false))

  // each page is read after the last message of the one before; a page past the end is read again when following
  const pages = useInfiniteQuery({
    queryKey: ['topics', topic, 'messages', origin ?? ''],
    initialPageParam: undefined as string | undefined,
    queryFn: ({ pageParam, signal }) =>
      getTopicMessages(topic, { after: pageParam, since: pageParam ? undefined : origin, limit: PAGE }, signal),
    getNextPageParam: (lastPage, _all, lastParam) => lastPage.messages[lastPage.messages.length - 1]?.id ?? lastParam,
    retry: false,
    staleTime: Infinity,
  })

  const read = pages.data?.pages ?? []
  const messages = read.flatMap((page) => page.messages)
  const end = read[read.length - 1]?.end ?? false
  const encrypted = read[0]?.encrypted ?? false
  const loading = pages.isLoading
  const problem = pages.error
  const selected = chosen ?? messages[0] ?? null
  const lastShown = messages[messages.length - 1]?.id ?? null
  const headId = head.data?.last?.id ?? null
  const { fetchNextPage, isFetchingNextPage } = pages

  React.useEffect(() => {
    if (follow && end && headId && headId !== lastShown && !isFetchingNextPage) {
      void fetchNextPage()
    }
  }, [follow, end, headId, lastShown, isFetchingNextPage, fetchNextPage])

  if (problem && messages.length === 0) {
    const missing = problem instanceof DcApiError && problem.kind === 'not-found'
    return (
      <div className="p-6">
        <Notice tone={missing ? 'plain' : 'danger'} title={missing ? `No topic ${topic}` : 'The topic could not be read'}>
          {missing
            ? 'Nothing has been published to it yet. It appears once a task writes its first entry.'
            : problem instanceof DcApiError
              ? (problem.serverMessage ?? problem.message)
              : problem.message}
        </Notice>
      </div>
    )
  }

  const last = head.data?.last ?? null

  return (
    <div className="grid h-full min-h-0 grid-cols-1 xl:grid-cols-[minmax(20rem,26rem)_minmax(0,1fr)]">
      <div className="flex min-h-0 flex-col border-line xl:border-r">
        <div className="flex flex-wrap items-center gap-x-3 gap-y-2 border-b border-line bg-surface px-3 py-2">
          <form
            className="flex items-center gap-1.5"
            onSubmit={(event) => {
              event.preventDefault()
              const instant = since ? new Date(since) : null
              setChosen(null)
              setOrigin(instant && !Number.isNaN(instant.getTime()) ? instant.toISOString() : undefined)
            }}
          >
            <label htmlFor="since" className="text-xs text-ink-faint">
              from
            </label>
            <Input
              id="since"
              type="datetime-local"
              value={since}
              onChange={(event) => setSince(event.target.value)}
              className="h-7 w-48 px-1.5 text-xs"
            />
            <Button type="submit" variant="outline" size="sm" className="h-7">
              Go
            </Button>
          </form>
          <label className="ml-auto flex items-center gap-1.5 text-xs text-ink-muted">
            <input
              type="checkbox"
              checked={follow}
              onChange={(event) => setFollow(event.target.checked)}
              className="accent-[var(--accent-strong)]"
            />
            follow
          </label>
        </div>

        <div className="flex items-center gap-2 border-b border-line px-3 py-1.5 text-xs text-ink-faint">
          <span className="num">
            {messages.length} shown{end ? ', to the end' : ''}
          </span>
          {encrypted ? (
            <span className="flex items-center gap-1 text-warn">
              <Lock className="h-3 w-3" aria-hidden="true" />
              encrypted
            </span>
          ) : null}
          {last ? <span className="num ml-auto">last {clock(last.timestamp)}</span> : null}
        </div>

        <div className="min-h-0 flex-1 overflow-y-auto px-3 py-2">
          {loading ? (
            <p className="text-ink-muted">Reading…</p>
          ) : messages.length === 0 ? (
            origin ? (
              <p className="text-ink-muted">Nothing was published from that time on.</p>
            ) : (
              <div className="max-w-[60ch] text-ink-muted">
                <p>Nothing can be read in this topic yet.</p>
                <p className="mt-1 text-sm text-ink-faint">
                  While a task runs, its entries appear once the storage has flushed them, which can take a minute. A server that keeps
                  its topics in memory (
                  <span className="font-mono">rawdata.client.provider=memory</span>) has nothing to read here.
                </p>
              </div>
            )
          ) : (
            <ol className="stream-rail">
              {messages.map((message) => {
                const record = message.contents.length === 0
                const bytes = message.contents.reduce((sum, content) => sum + content.bytes, 0)
                return (
                  <li key={message.id} className="relative">
                    <span className="stream-dot" data-kind={record ? 'record' : undefined} aria-hidden="true" />
                    <button
                      type="button"
                      onClick={() => setChosen(message)}
                      aria-current={selected?.id === message.id ? 'true' : undefined}
                      className={cn(
                        'flex w-full items-baseline gap-3 rounded-sm px-2 py-1 text-left',
                        selected?.id === message.id ? 'bg-teal-wash' : 'hover:bg-sunken',
                      )}
                    >
                      <span className="min-w-0 flex-1 truncate font-mono text-[0.8125rem] text-ink">{message.position}</span>
                      <span className="num shrink-0 text-xs text-ink-faint">
                        {message.contents.length > 0 ? size(bytes) : ''}
                      </span>
                      <span className="num w-16 shrink-0 text-right text-xs text-ink-faint">{clock(message.timestamp)}</span>
                    </button>
                  </li>
                )
              })}
            </ol>
          )}
          {!loading && !end ? (
            <div className="py-2 pl-6">
              <Button type="button" variant="outline" size="sm" disabled={isFetchingNextPage} onClick={() => void fetchNextPage()}>
                Read the next {PAGE}
              </Button>
            </div>
          ) : null}
          {!loading && end && messages.length > 0 ? (
            <p className="py-2 pl-6 text-xs text-ink-faint">
              {follow ? 'At the end. New entries appear as they are published.' : 'The end of the topic.'}
            </p>
          ) : null}
        </div>
      </div>

      <div className="min-h-[24rem] min-w-0 border-t border-line xl:min-h-0 xl:border-t-0">
        {selected ? (
          <ContentView key={selected.id} topic={topic} message={selected} />
        ) : (
          <p className="p-6 text-ink-muted">Choose a position to read its content.</p>
        )}
      </div>
    </div>
  )
}

/** The topics of the server and what they hold, during a run and after it. */
export function ContentPage({ topic }: { topic?: string }) {
  const topics = useQuery({ ...topicsQueryOptions(), retry: false })
  const health = useQuery(healthQueryOptions(undefined, POLL_MS.healthIdle))
  const all = React.useMemo(() => [...(topics.data ?? [])].sort((a, b) => a.localeCompare(b)), [topics.data])
  const running = React.useMemo(() => {
    const names = new Set<string>()
    for (const worker of health.data?.['worker-history'] ?? []) {
      const topic = worker['content-stream']?.topic
      if (worker.status === 'RUNNING' && topic) names.add(topic)
    }
    return names
  }, [health.data])
  const [filter, setFilter] = React.useState('')
  const entries = topicsOfEntries(all)
  const shown = matching(entries, filter, running)

  const base = topic && topic.endsWith('-pages') && all.includes(topic.slice(0, -6)) ? topic.slice(0, -6) : topic
  const listedRecords = base ? recordsOf(base, all) : null
  // GET /topics does not list a page topic that only a task wrote, so it is asked for by its name
  const unlisted = base && !base.endsWith('-pages') && !listedRecords ? `${base}-pages` : null
  const unlistedHead = useQuery({
    ...topicHeadQueryOptions(unlisted ?? '', base && running.has(base) ? POLL_MS.healthIdle : false),
    enabled: unlisted !== null,
    retry: false,
  })
  const records = listedRecords ?? (unlistedHead.data?.last ? unlisted : null)

  if (topics.isError) {
    return (
      <Page area="Content" title="What the topics contain">
        <Notice tone="danger" title="The topics could not be listed">
          {topics.error instanceof DcApiError ? (topics.error.serverMessage ?? topics.error.message) : null}
        </Notice>
      </Page>
    )
  }

  if (!topics.isLoading && all.length === 0 && !topic) {
    return (
      <Page
        area="Content"
        title="What the topics contain"
        lede="Every entry a specification collects is published as a position on its topic, with the document the source returned and a manifest of how dc fetched it."
      >
        <Notice title="No topic yet">
          A topic appears when a task publishes its first entry.{' '}
          <Link to="/" className="text-accent-foreground underline underline-offset-2">
            Write a specification
          </Link>{' '}
          and run it.
        </Notice>
      </Page>
    )
  }

  return (
    <div className="grid h-full min-h-0 grid-cols-1 lg:grid-cols-[15rem_minmax(0,1fr)]">
      <nav
        aria-label="Topics"
        className={cn('min-h-0 flex-col border-line bg-surface lg:border-r', topic ? 'hidden lg:flex' : 'flex')}
      >
        <div className="flex items-baseline justify-between border-b border-line px-3 py-3">
          <h2 className="eyebrow">Topics</h2>
          <span className="num text-xs text-ink-faint" role="status">
            {filter.trim() ? `${shown.length} of ${entries.length}` : entries.length}
          </span>
        </div>
        {entries.length > FILTER_FROM ? (
          <div className="border-b border-line px-3 py-2">
            <Input
              type="search"
              aria-label="Filter topics"
              placeholder="Filter topics"
              value={filter}
              onChange={(event) => setFilter(event.target.value)}
              className="h-8"
            />
          </div>
        ) : null}
        <div className="min-h-0 flex-1 lg:overflow-y-auto">
          {shown.length > 0 ? (
            <Topics topics={shown} selected={topic ?? null} running={running} />
          ) : filter.trim() ? (
            <p className="px-3 py-3 text-sm text-ink-muted">No topic matches the filter.</p>
          ) : null}
        </div>
      </nav>

      <section className="flex min-h-0 min-w-0 flex-col">
        {topic && base ? (
          <>
            <header className="flex flex-wrap items-center gap-x-4 gap-y-1 border-b border-line bg-surface px-4 py-2.5">
              <div className="min-w-0">
                <div className="eyebrow">Topic</div>
                <h1 className="truncate font-mono text-[0.9375rem] font-medium text-ink">{base}</h1>
              </div>
              {running.has(base) ? <Chip tone="ok">a task is writing to it</Chip> : null}
              {records ? (
                <nav aria-label="Stream" className="ml-auto flex overflow-hidden rounded-sm border border-line text-sm">
                  <Link
                    to="/content/$topic"
                    params={{ topic: base }}
                    className={cn('px-2.5 py-1', topic === base ? 'bg-teal-wash text-accent-foreground' : 'text-ink-muted hover:bg-sunken')}
                  >
                    Entries
                  </Link>
                  <Link
                    to="/content/$topic"
                    params={{ topic: records }}
                    title="What dc stores about each page so that a run can resume"
                    className={cn('px-2.5 py-1', topic === records ? 'bg-teal-wash text-accent-foreground' : 'text-ink-muted hover:bg-sunken')}
                  >
                    Run records
                  </Link>
                </nav>
              ) : null}
            </header>
            <div className="min-h-0 flex-1">
              <Stream key={topic} topic={topic} live={running.has(base)} />
            </div>
          </>
        ) : (
          <div className="hidden p-8 text-ink-muted lg:block">Choose a topic to read its stream.</div>
        )}
      </section>
    </div>
  )
}
