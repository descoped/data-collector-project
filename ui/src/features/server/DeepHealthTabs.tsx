import { useMemo, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { ChevronDown, ChevronRight, RefreshCw, Search } from 'lucide-react'
import { healthQueryOptions } from '@/api/queries'
import { DcApiError, type HealthThreadEntry } from '@/api/types'
import { CodeBlock } from '@/components/shared/CodeBlock'
import { StatePanel } from '@/components/shared/StatePanel'
import { StatusBadge, type StatusTone } from '@/components/shared/StatusBadge'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from '@/components/ui/collapsible'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'

type DeepTab = 'config' | 'contexts' | 'runtime' | 'threads'

const MASKED_VALUE = '****'

function getThreadStateTone(state: string | undefined): StatusTone {
  switch (state) {
    case 'RUNNABLE':
      return 'success'
    case 'BLOCKED':
      return 'danger'
    case 'WAITING':
    case 'TIMED_WAITING':
      return 'warning'
    default:
      return 'neutral'
  }
}

function getThreadStackLines(thread: HealthThreadEntry): string[] {
  const raw = thread.stackTrace ?? thread['stack-trace']
  if (Array.isArray(raw)) {
    return raw.map((line) => String(line))
  }
  if (typeof raw === 'string' && raw.trim().length > 0) {
    return raw.split('\n')
  }
  return []
}

function getThreadTypeLabel(thread: HealthThreadEntry): string {
  if (typeof thread.type === 'string' && thread.type.trim().length > 0) {
    return thread.type
  }
  if (typeof thread.daemon === 'boolean') {
    return thread.daemon ? 'Daemon' : 'Normal'
  }
  return '—'
}

function ThreadRowItem({ thread, rowKey }: { thread: HealthThreadEntry; rowKey: string }) {
  const [open, setOpen] = useState(false)
  const stackLines = getThreadStackLines(thread)
  const hasStack = stackLines.length > 0

  return (
    <Collapsible key={rowKey} open={open} onOpenChange={setOpen} className="rounded-md border border-border bg-background/60 p-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="min-w-0 space-y-0.5">
          <div className="flex flex-wrap items-center gap-2">
            <span className="font-mono text-xs font-semibold break-all text-foreground">
              {thread.name || 'Unnamed thread'}
            </span>
            {thread.id !== undefined ? (
              <span className="font-mono text-xs text-muted-foreground">#{thread.id}</span>
            ) : null}
          </div>
          <div className="flex flex-wrap items-center gap-2 text-xs text-muted-foreground">
            <span>Type: {getThreadTypeLabel(thread)}</span>
            {thread.priority !== undefined ? <span>· Priority: {thread.priority}</span> : null}
          </div>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <StatusBadge tone={getThreadStateTone(thread.state)} label={thread.state || 'UNKNOWN'} />
          {hasStack ? (
            <CollapsibleTrigger asChild>
              <Button
                type="button"
                variant="outline"
                size="sm"
                aria-expanded={open}
                className="gap-1"
              >
                {open ? (
                  <ChevronDown className="h-3.5 w-3.5" aria-hidden="true" />
                ) : (
                  <ChevronRight className="h-3.5 w-3.5" aria-hidden="true" />
                )}
                <span>{open ? 'Hide stack trace' : `Stack trace (${stackLines.length})`}</span>
              </Button>
            </CollapsibleTrigger>
          ) : (
            <span className="text-xs text-muted-foreground">No stack frames</span>
          )}
        </div>
      </div>

      {hasStack ? (
        <CollapsibleContent className="mt-3">
          <CodeBlock label="Stack trace" text={stackLines.join('\n')} maxHeightClass="max-h-64" />
        </CollapsibleContent>
      ) : null}
    </Collapsible>
  )
}

function ConfigTabPanel({ active }: { active: boolean }) {
  const [filter, setFilter] = useState('')
  const query = useQuery({
    ...healthQueryOptions({ config: true }, false),
    enabled: active,
  })

  const entries = useMemo(() => {
    const config = query.data?.configuration ?? {}
    return Object.keys(config).sort((a, b) => a.localeCompare(b))
  }, [query.data?.configuration])

  const filteredKeys = useMemo(() => {
    const needle = filter.trim().toLowerCase()
    if (!needle) return entries
    return entries.filter((key) => key.toLowerCase().includes(needle))
  }, [entries, filter])

  if (query.isLoading && !query.data) {
    return (
      <StatePanel
        variant="loading"
        title="Loading configuration keys"
        description="Reading masked keys from /health?config."
      />
    )
  }

  if (query.isError) {
    return (
      <StatePanel
        variant="error"
        title="Could not load configuration"
        description={
          query.error instanceof DcApiError
            ? query.error.message
            : 'Server not reachable. Check that dc is running.'
        }
        action={
          <Button type="button" variant="outline" size="sm" onClick={() => void query.refetch()}>
            Retry
          </Button>
        }
      />
    )
  }

  return (
    <div className="space-y-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="w-full sm:w-80">
          <Label htmlFor="config-key-filter" className="sr-only">
            Filter configuration keys
          </Label>
          <div className="relative">
            <Search
              className="pointer-events-none absolute top-1/2 left-2.5 h-4 w-4 -translate-y-1/2 text-muted-foreground"
              aria-hidden="true"
            />
            <Input
              id="config-key-filter"
              type="search"
              value={filter}
              onChange={(event) => setFilter(event.target.value)}
              placeholder="Filter configuration keys…"
              className="pl-8"
            />
          </div>
        </div>
        <div className="flex items-center gap-2">
          <span className="text-xs text-muted-foreground">
            {filteredKeys.length} of {entries.length} keys · every value masked
          </span>
          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={query.isFetching}
            onClick={() => void query.refetch()}
          >
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
            <span>Refresh</span>
          </Button>
        </div>
      </div>

      {entries.length === 0 ? (
        <StatePanel
          variant="empty"
          title="No configuration keys reported"
          description="The server returned an empty configuration map."
        />
      ) : filteredKeys.length === 0 ? (
        <StatePanel
          variant="empty"
          title="No matching keys"
          description={`No configuration key matches "${filter.trim()}".`}
          action={
            <Button type="button" variant="outline" size="sm" onClick={() => setFilter('')}>
              Clear filter
            </Button>
          }
        />
      ) : (
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>Key</TableHead>
              <TableHead className="w-28">Value</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {filteredKeys.map((key) => (
              <TableRow key={key}>
                <TableCell className="font-mono text-xs break-all">{key}</TableCell>
                <TableCell className="font-mono text-xs text-muted-foreground">{MASKED_VALUE}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </div>
  )
}

function ContextsTabPanel({ active }: { active: boolean }) {
  const query = useQuery({
    ...healthQueryOptions({ contexts: true }, false),
    enabled: active,
  })

  if (query.isLoading && !query.data) {
    return (
      <StatePanel
        variant="loading"
        title="Loading HTTP contexts"
        description="Reading registered routes from /health?contexts."
      />
    )
  }

  if (query.isError) {
    return (
      <StatePanel
        variant="error"
        title="Could not load contexts"
        description={
          query.error instanceof DcApiError
            ? query.error.message
            : 'Server not reachable. Check that dc is running.'
        }
        action={
          <Button type="button" variant="outline" size="sm" onClick={() => void query.refetch()}>
            Retry
          </Button>
        }
      />
    )
  }

  const contexts = query.data?.contexts ?? []

  return (
    <div className="space-y-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span className="text-xs text-muted-foreground">
          {contexts.length} registered controller context{contexts.length === 1 ? '' : 's'}
        </span>
        <Button
          type="button"
          variant="outline"
          size="sm"
          disabled={query.isFetching}
          onClick={() => void query.refetch()}
        >
          <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
          <span>Refresh</span>
        </Button>
      </div>

      {contexts.length === 0 ? (
        <StatePanel
          variant="empty"
          title="No contexts reported"
          description="The server did not return any controller contexts."
        />
      ) : (
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>Context path</TableHead>
              <TableHead>Allowed methods</TableHead>
              <TableHead>Controller</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {contexts.map((ctx, index) => (
              <TableRow key={`${ctx.contextPath}-${ctx.controller}-${index}`}>
                <TableCell className="whitespace-nowrap font-mono text-xs font-medium">
                  {ctx.contextPath || '/'}
                </TableCell>
                <TableCell>
                  <div className="flex flex-wrap gap-1">
                    {(ctx.allowedMethods ?? []).map((method) => (
                      <Badge key={method} variant="secondary" className="font-mono text-[11px]">
                        {method}
                      </Badge>
                    ))}
                  </div>
                </TableCell>
                <TableCell className="font-mono text-xs text-muted-foreground break-all">{ctx.controller}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </div>
  )
}

function RuntimeTabPanel({ active }: { active: boolean }) {
  const query = useQuery({
    ...healthQueryOptions({ runtime: true }, false),
    enabled: active,
  })

  if (query.isLoading && !query.data) {
    return (
      <StatePanel
        variant="loading"
        title="Loading runtime metrics"
        description="Reading JVM memory and CPU data from /health?runtime."
      />
    )
  }

  if (query.isError) {
    return (
      <StatePanel
        variant="error"
        title="Could not load runtime info"
        description={
          query.error instanceof DcApiError
            ? query.error.message
            : 'Server not reachable. Check that dc is running.'
        }
        action={
          <Button type="button" variant="outline" size="sm" onClick={() => void query.refetch()}>
            Retry
          </Button>
        }
      />
    )
  }

  const runtime = query.data?.runtime
  if (!runtime) {
    return (
      <StatePanel
        variant="empty"
        title="No runtime info reported"
        description="The server did not return a runtime section."
      />
    )
  }

  const usedMb = Math.max(0, runtime.totalMemoryInMegaBytes - runtime.freeMemoryInMegaBytes)
  const maxPct =
    runtime.maxMemoryInMegaBytes > 0
      ? Math.min(100, Math.round((usedMb / runtime.maxMemoryInMegaBytes) * 100))
      : 0

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span className="text-xs text-muted-foreground">JVM runtime snapshot from /health?runtime</span>
        <Button
          type="button"
          variant="outline"
          size="sm"
          disabled={query.isFetching}
          onClick={() => void query.refetch()}
        >
          <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
          <span>Refresh</span>
        </Button>
      </div>

      <dl className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-4">
        <div className="rounded-md border border-border p-3">
          <dt className="text-xs font-medium text-muted-foreground">Available processors</dt>
          <dd className="mt-1 font-mono text-lg font-bold">{runtime.availableProcessors}</dd>
        </div>
        <div className="rounded-md border border-border p-3">
          <dt className="text-xs font-medium text-muted-foreground">Used memory</dt>
          <dd className="mt-1 font-mono text-lg font-bold">{usedMb.toLocaleString()} MiB</dd>
        </div>
        <div className="rounded-md border border-border p-3">
          <dt className="text-xs font-medium text-muted-foreground">Free / Total heap</dt>
          <dd className="mt-1 font-mono text-lg font-bold">
            {runtime.freeMemoryInMegaBytes.toLocaleString()} / {runtime.totalMemoryInMegaBytes.toLocaleString()} MiB
          </dd>
        </div>
        <div className="rounded-md border border-border p-3">
          <dt className="text-xs font-medium text-muted-foreground">Max heap</dt>
          <dd className="mt-1 font-mono text-lg font-bold">{runtime.maxMemoryInMegaBytes.toLocaleString()} MiB</dd>
        </div>
      </dl>

      <div className="space-y-1.5">
        <div className="flex items-center justify-between text-xs text-muted-foreground">
          <span>Heap usage vs max</span>
          <span className="font-mono">{maxPct}%</span>
        </div>
        <div
          role="progressbar"
          aria-label="JVM heap usage percentage"
          aria-valuenow={maxPct}
          aria-valuemin={0}
          aria-valuemax={100}
          className="h-2 w-full overflow-hidden rounded-full bg-muted"
        >
          <div className="h-full rounded-full bg-primary transition-all" style={{ width: `${maxPct}%` }} />
        </div>
      </div>
    </div>
  )
}

function ThreadsTabPanel({ active }: { active: boolean }) {
  const [filter, setFilter] = useState('')
  const query = useQuery({
    ...healthQueryOptions({ threads: true }, false),
    enabled: active,
  })

  const threadInfo = query.data?.['thread-info']

  const groupedThreads = useMemo(() => {
    const groups = threadInfo?.threads ?? {}
    const needle = filter.trim().toLowerCase()
    const result: Array<{ groupName: string; threads: HealthThreadEntry[] }> = []

    for (const [groupName, list] of Object.entries(groups)) {
      const threads = Array.isArray(list) ? list : []
      const matched = needle
        ? threads.filter(
            (t) =>
              groupName.toLowerCase().includes(needle) ||
              (t.name ?? '').toLowerCase().includes(needle) ||
              (t.state ?? '').toLowerCase().includes(needle),
          )
        : threads
      if (matched.length > 0) {
        result.push({ groupName, threads: matched })
      }
    }

    return result.sort((a, b) => a.groupName.localeCompare(b.groupName))
  }, [threadInfo?.threads, filter])

  if (query.isLoading && !query.data) {
    return (
      <StatePanel
        variant="loading"
        title="Loading JVM threads"
        description="Reading thread groups and stack traces from /health?threads."
      />
    )
  }

  if (query.isError) {
    return (
      <StatePanel
        variant="error"
        title="Could not load thread info"
        description={
          query.error instanceof DcApiError
            ? query.error.message
            : 'Server not reachable. Check that dc is running.'
        }
        action={
          <Button type="button" variant="outline" size="sm" onClick={() => void query.refetch()}>
            Retry
          </Button>
        }
      />
    )
  }

  if (!threadInfo || !threadInfo.threads || Object.keys(threadInfo.threads).length === 0) {
    return (
      <StatePanel
        variant="empty"
        title="No thread info reported"
        description="The server did not return any thread groups."
      />
    )
  }

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="w-full sm:w-80">
          <Label htmlFor="threads-filter" className="sr-only">
            Filter threads
          </Label>
          <div className="relative">
            <Search
              className="pointer-events-none absolute top-1/2 left-2.5 h-4 w-4 -translate-y-1/2 text-muted-foreground"
              aria-hidden="true"
            />
            <Input
              id="threads-filter"
              type="search"
              value={filter}
              onChange={(event) => setFilter(event.target.value)}
              placeholder="Filter by thread name, group, or state…"
              className="pl-8"
            />
          </div>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <span className="text-xs text-muted-foreground">
            {threadInfo['thread-group-count'] ?? Object.keys(threadInfo.threads).length} groups ·{' '}
            {threadInfo['thread-count'] ?? 0} threads
          </span>
          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={query.isFetching}
            onClick={() => void query.refetch()}
          >
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
            <span>Refresh</span>
          </Button>
        </div>
      </div>

      {groupedThreads.length === 0 ? (
        <StatePanel
          variant="empty"
          title="No matching threads"
          description={`No thread matches "${filter.trim()}".`}
          action={
            <Button type="button" variant="outline" size="sm" onClick={() => setFilter('')}>
              Clear filter
            </Button>
          }
        />
      ) : (
        <div className="space-y-4">
          {groupedThreads.map(({ groupName, threads }) => (
            <section
              key={groupName}
              aria-label={`Thread group ${groupName}`}
              className="space-y-2 rounded-lg border border-border p-3"
            >
              <div className="flex items-center justify-between gap-2">
                <h3 className="font-mono text-sm font-semibold">{groupName}</h3>
                <Badge variant="secondary">
                  {threads.length} thread{threads.length === 1 ? '' : 's'}
                </Badge>
              </div>
              <div className="space-y-2">
                {threads.map((thread, idx) => (
                  <ThreadRowItem
                    key={`${groupName}-${thread.id ?? idx}-${thread.name ?? idx}`}
                    rowKey={`${groupName}-${thread.id ?? idx}`}
                    thread={thread}
                  />
                ))}
              </div>
            </section>
          ))}
        </div>
      )}
    </div>
  )
}

export function DeepHealthTabs() {
  const [activeTab, setActiveTab] = useState<DeepTab>('config')

  return (
    <Card className="min-w-0">
      <CardHeader>
        <CardTitle>Deep health inspection</CardTitle>
        <CardDescription>
          On-demand server diagnostics. Each tab fetches its section only when opened.
        </CardDescription>
      </CardHeader>
      <CardContent>
        <Tabs value={activeTab} onValueChange={(value) => setActiveTab(value as DeepTab)}>
          <TabsList aria-label="Deep health sections">
            <TabsTrigger value="config">Configuration</TabsTrigger>
            <TabsTrigger value="contexts">Contexts</TabsTrigger>
            <TabsTrigger value="runtime">Runtime</TabsTrigger>
            <TabsTrigger value="threads">Threads</TabsTrigger>
          </TabsList>

          <TabsContent value="config">
            <ConfigTabPanel active={activeTab === 'config'} />
          </TabsContent>
          <TabsContent value="contexts">
            <ContextsTabPanel active={activeTab === 'contexts'} />
          </TabsContent>
          <TabsContent value="runtime">
            <RuntimeTabPanel active={activeTab === 'runtime'} />
          </TabsContent>
          <TabsContent value="threads">
            <ThreadsTabPanel active={activeTab === 'threads'} />
          </TabsContent>
        </Tabs>
      </CardContent>
    </Card>
  )
}
