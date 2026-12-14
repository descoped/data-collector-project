import * as React from 'react'
import { Link } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import { RefreshCw, RotateCcw } from 'lucide-react'
import { metricsQueryOptions, POLL_MS } from '@/api/queries'
import { StatePanel } from '@/components/shared/StatePanel'
import { StatusBadge } from '@/components/shared/StatusBadge'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { cn } from '@/lib/cn'
import {
  appendMetricsSample,
  createEmptyMetricsBuffer,
  METRICS_MAX_SAMPLES,
  type MetricsBufferState,
} from './metrics-buffer'
import { SvgLineChart } from './SvgLineChart'

function formatRate(v: number): string {
  if (v === 0) return '0'
  if (v >= 100) return v.toFixed(0)
  if (v >= 10) return v.toFixed(1)
  return v.toFixed(2)
}

function formatMs(v: number): string {
  if (v >= 1000) return `${(v / 1000).toFixed(2)}s`
  if (v >= 100) return v.toFixed(0)
  if (v >= 10) return v.toFixed(1)
  return v.toFixed(2)
}

function formatInteger(v: number): string {
  return Math.round(v).toLocaleString()
}

function statusBadgeVariant(code: string): 'success' | 'warning' | 'danger' | 'secondary' {
  if (code.startsWith('2')) return 'success'
  if (code.startsWith('3')) return 'secondary'
  if (code === '429' || code.startsWith('4')) return 'warning'
  if (code.startsWith('5')) return 'danger'
  return 'secondary'
}

export function MetricsPage() {
  const metricsQuery = useQuery(metricsQueryOptions(undefined, POLL_MS.metricsActive))
  const [buffer, setBuffer] = React.useState<MetricsBufferState>(() => createEmptyMetricsBuffer())
  const lastIngestedRef = React.useRef<number>(0)
  const [selectedHost, setSelectedHost] = React.useState<string>('')

  React.useEffect(() => {
    if (metricsQuery.data === undefined || metricsQuery.dataUpdatedAt <= 0) return
    if (metricsQuery.dataUpdatedAt === lastIngestedRef.current) return
    lastIngestedRef.current = metricsQuery.dataUpdatedAt
    setBuffer((prev) => appendMetricsSample(prev, metricsQuery.data, metricsQuery.dataUpdatedAt))
  }, [metricsQuery.data, metricsQuery.dataUpdatedAt])

  const activeHost =
    selectedHost && buffer.hostNames.includes(selectedHost) ? selectedHost : (buffer.hostNames[0] ?? '')

  const latest = buffer.points.length > 0 ? buffer.points[buffer.points.length - 1] : null
  const statusEntries = Object.entries(buffer.statusCodeCounts).sort(([a], [b]) => a.localeCompare(b))
  const hostSnapshots = Object.values(buffer.latestHosts).sort((a, b) => a.host.localeCompare(b.host))
  const allHostBudgets = hostSnapshots.flatMap((h) =>
    h.budgets.map((b) => ({ host: h.host, ...b })),
  )

  const handleResetWindow = () => {
    lastIngestedRef.current = 0
    setBuffer(createEmptyMetricsBuffer())
    void metricsQuery.refetch()
  }

  const errorMessage =
    metricsQuery.error instanceof Error
      ? metricsQuery.error.message
      : 'Could not read metrics from the server.'

  return (
    <div className="space-y-5">
      <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <div className="space-y-1">
          <h1 className="text-2xl font-bold tracking-tight">Metrics</h1>
          <p className="text-sm text-muted-foreground">
            Live Prometheus counters, rates, latency percentiles, and host-limiter series over a 10-minute browser
            window.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <StatusBadge
            tone={metricsQuery.isError ? 'danger' : 'running'}
            label={
              metricsQuery.isError
                ? 'Poll failed'
                : `Polling 2s (${buffer.points.length}/${METRICS_MAX_SAMPLES})`
            }
          />
          <Button
            type="button"
            variant="outline"
            size="sm"
            onClick={() => void metricsQuery.refetch()}
            disabled={metricsQuery.isFetching}
          >
            <RefreshCw className={cn('h-4 w-4', metricsQuery.isFetching && 'animate-spin')} aria-hidden="true" />
            <span>Refresh</span>
          </Button>
          {buffer.points.length > 0 ? (
            <Button type="button" variant="outline" size="sm" onClick={handleResetWindow}>
              <RotateCcw className="h-4 w-4" aria-hidden="true" />
              <span>Reset window</span>
            </Button>
          ) : null}
        </div>
      </div>

      {metricsQuery.isError && buffer.points.length > 0 ? (
        <StatePanel
          variant="error"
          title="Latest metrics scrape failed"
          description={errorMessage}
          action={
            <Button type="button" variant="outline" size="sm" onClick={() => void metricsQuery.refetch()}>
              Try again
            </Button>
          }
        />
      ) : null}

      {metricsQuery.isLoading && buffer.points.length === 0 ? (
        <StatePanel
          variant="loading"
          title="Loading metrics"
          description="Reading Prometheus metrics from dc."
        />
      ) : metricsQuery.isError && buffer.points.length === 0 ? (
        <StatePanel
          variant="error"
          title="Could not load metrics"
          description={errorMessage}
          action={
            <Button type="button" variant="outline" size="sm" onClick={() => void metricsQuery.refetch()}>
              Try again
            </Button>
          }
        />
      ) : !buffer.hasActivity ? (
        <StatePanel
          variant="empty"
          title="No data yet. Start a task."
          description="Prometheus counters, latency percentiles, and host charts appear once a task runs."
          action={
            <Button asChild size="sm">
              <Link to="/editor">Open Editor</Link>
            </Button>
          }
        />
      ) : (
        <div className="space-y-6">
          {/* 1. Tasks */}
          <section aria-label="Task metrics">
          <Card>
            <CardHeader>
              <CardTitle>Tasks</CardTitle>
              <CardDescription>Worker starts and finishes recorded since the server started.</CardDescription>
            </CardHeader>
            <CardContent className="space-y-4">
              <dl className="grid grid-cols-2 gap-3 sm:grid-cols-4">
                <div className="rounded-md border border-border bg-muted/30 p-3">
                  <dt className="text-xs text-muted-foreground">Started total</dt>
                  <dd className="mt-1 font-mono text-lg font-semibold tabular-nums">
                    {formatInteger(latest?.tasksStartedTotal ?? 0)}
                  </dd>
                </div>
                <div className="rounded-md border border-border bg-muted/30 p-3">
                  <dt className="text-xs text-muted-foreground">Finished total</dt>
                  <dd className="mt-1 font-mono text-lg font-semibold tabular-nums">
                    {formatInteger(latest?.tasksFinishedTotal ?? 0)}
                  </dd>
                </div>
                <div className="rounded-md border border-border bg-muted/30 p-3">
                  <dt className="text-xs text-muted-foreground">In progress (delta)</dt>
                  <dd className="mt-1 font-mono text-lg font-semibold tabular-nums">
                    {formatInteger(Math.max(0, (latest?.tasksStartedTotal ?? 0) - (latest?.tasksFinishedTotal ?? 0)))}
                  </dd>
                </div>
                <div className="rounded-md border border-border bg-muted/30 p-3">
                  <dt className="text-xs text-muted-foreground">Specifications seen</dt>
                  <dd className="mt-1 font-mono text-lg font-semibold tabular-nums">{buffer.specBreakdown.length}</dd>
                </div>
              </dl>

              <SvgLineChart
                title="Worker tasks started and finished"
                subtitle="Cumulative count across the rolling browser window"
                points={buffer.points.map((p) => ({
                  timestampMs: p.timestampMs,
                  values: {
                    started: p.tasksStartedTotal,
                    finished: p.tasksFinishedTotal,
                  },
                }))}
                series={[
                  { key: 'started', label: 'Started', strokeClass: 'stroke-sky-600 dark:stroke-sky-400' },
                  {
                    key: 'finished',
                    label: 'Finished',
                    strokeClass: 'stroke-emerald-600 dark:stroke-emerald-400',
                    dashArray: '6 3',
                  },
                ]}
                valueFormatter={formatInteger}
              />

              {buffer.specBreakdown.length > 0 ? (
                <Table>
                  <TableHeader>
                    <TableRow>
                      <TableHead>Specification</TableHead>
                      <TableHead>Started</TableHead>
                      <TableHead>Completed</TableHead>
                      <TableHead>Canceled</TableHead>
                      <TableHead>Failed</TableHead>
                    </TableRow>
                  </TableHeader>
                  <TableBody>
                    {buffer.specBreakdown.map((row) => (
                      <TableRow key={row.specification}>
                        <TableCell className="font-mono text-xs font-medium">{row.specification}</TableCell>
                        <TableCell className="font-mono tabular-nums">{formatInteger(row.started)}</TableCell>
                        <TableCell className="font-mono tabular-nums">{formatInteger(row.completed)}</TableCell>
                        <TableCell className="font-mono tabular-nums">{formatInteger(row.canceled)}</TableCell>
                        <TableCell className="font-mono tabular-nums">{formatInteger(row.failed)}</TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              ) : null}
            </CardContent>
          </Card>
          </section>

          {/* 2. Requests */}
          <section aria-label="Request metrics">
          <Card>
            <CardHeader>
              <CardTitle>Requests</CardTitle>
              <CardDescription>
                Request rates per second, status code breakdown, and response latency percentiles.
              </CardDescription>
            </CardHeader>
            <CardContent className="space-y-4">
              {statusEntries.length > 0 ? (
                <div className="space-y-1.5">
                  <h3 className="text-xs font-semibold uppercase tracking-wide text-muted-foreground">
                    Status breakdown
                  </h3>
                  <div className="flex flex-wrap gap-2">
                    {statusEntries.map(([code, count]) => (
                      <Badge key={code} variant={statusBadgeVariant(code)} className="font-mono tabular-nums">
                        HTTP {code}: {formatInteger(count)}
                      </Badge>
                    ))}
                  </div>
                </div>
              ) : null}

              <div className="grid gap-4 lg:grid-cols-2">
                <SvgLineChart
                  title="Request rate"
                  subtitle="Computed from consecutive counter deltas"
                  unit="req/s"
                  points={buffer.points.map((p) => ({
                    timestampMs: p.timestampMs,
                    values: {
                      started: p.requestsStartedRate,
                      completed: p.requestsCompletedRate,
                      retries: p.requestsRetryRate,
                      failures: p.requestsFailureRate,
                    },
                  }))}
                  series={[
                    { key: 'started', label: 'Started', strokeClass: 'stroke-sky-600 dark:stroke-sky-400' },
                    {
                      key: 'completed',
                      label: 'Completed',
                      strokeClass: 'stroke-emerald-600 dark:stroke-emerald-400',
                      dashArray: '6 3',
                    },
                    {
                      key: 'retries',
                      label: 'Retries',
                      strokeClass: 'stroke-amber-600 dark:stroke-amber-400',
                      dashArray: '2 3',
                    },
                    {
                      key: 'failures',
                      label: 'Failures',
                      strokeClass: 'stroke-rose-600 dark:stroke-rose-400',
                      dashArray: '10 3 2 3',
                    },
                  ]}
                  valueFormatter={formatRate}
                />

                <SvgLineChart
                  title="Request duration percentiles"
                  subtitle="Interpolated from cumulative histogram buckets"
                  unit="ms"
                  points={buffer.points.map((p) => ({
                    timestampMs: p.timestampMs,
                    values: {
                      p50: p.requestDurationP50Ms,
                      p95: p.requestDurationP95Ms,
                      p99: p.requestDurationP99Ms,
                    },
                  }))}
                  series={[
                    { key: 'p50', label: 'p50', strokeClass: 'stroke-sky-600 dark:stroke-sky-400' },
                    {
                      key: 'p95',
                      label: 'p95',
                      strokeClass: 'stroke-amber-600 dark:stroke-amber-400',
                      dashArray: '6 3',
                    },
                    {
                      key: 'p99',
                      label: 'p99',
                      strokeClass: 'stroke-rose-600 dark:stroke-rose-400',
                      dashArray: '2 3',
                    },
                  ]}
                  valueFormatter={formatMs}
                />
              </div>
            </CardContent>
          </Card>
          </section>

          {/* 3. Pages & items */}
          <section aria-label="Pages and items metrics">
          <Card>
            <CardHeader>
              <CardTitle>Pages &amp; items</CardTitle>
              <CardDescription>Feed pages completed and parallel items started.</CardDescription>
            </CardHeader>
            <CardContent className="space-y-4">
              <dl className="grid grid-cols-2 gap-3 sm:grid-cols-4">
                <div className="rounded-md border border-border bg-muted/30 p-3">
                  <dt className="text-xs text-muted-foreground">Pages total</dt>
                  <dd className="mt-1 font-mono text-lg font-semibold tabular-nums">
                    {formatInteger(latest?.pagesTotal ?? 0)}
                  </dd>
                </div>
                <div className="rounded-md border border-border bg-muted/30 p-3">
                  <dt className="text-xs text-muted-foreground">Pages rate</dt>
                  <dd className="mt-1 font-mono text-lg font-semibold tabular-nums">
                    {formatRate(latest?.pagesRate ?? 0)} /s
                  </dd>
                </div>
                <div className="rounded-md border border-border bg-muted/30 p-3">
                  <dt className="text-xs text-muted-foreground">Items total</dt>
                  <dd className="mt-1 font-mono text-lg font-semibold tabular-nums">
                    {formatInteger(latest?.itemsTotal ?? 0)}
                  </dd>
                </div>
                <div className="rounded-md border border-border bg-muted/30 p-3">
                  <dt className="text-xs text-muted-foreground">Items rate</dt>
                  <dd className="mt-1 font-mono text-lg font-semibold tabular-nums">
                    {formatRate(latest?.itemsRate ?? 0)} /s
                  </dd>
                </div>
              </dl>

              <SvgLineChart
                title="Pages and items throughput"
                unit="/s"
                points={buffer.points.map((p) => ({
                  timestampMs: p.timestampMs,
                  values: {
                    pages: p.pagesRate,
                    items: p.itemsRate,
                  },
                }))}
                series={[
                  { key: 'pages', label: 'Pages', strokeClass: 'stroke-sky-600 dark:stroke-sky-400' },
                  {
                    key: 'items',
                    label: 'Items',
                    strokeClass: 'stroke-violet-600 dark:stroke-violet-400',
                    dashArray: '6 3',
                  },
                ]}
                valueFormatter={formatRate}
              />
            </CardContent>
          </Card>
          </section>

          {/* 4. Content stream */}
          <section aria-label="Content stream metrics">
          <Card>
            <CardHeader>
              <CardTitle>Content stream</CardTitle>
              <CardDescription>Published positions, page records, buffered entries, and write latency.</CardDescription>
            </CardHeader>
            <CardContent className="space-y-4">
              <dl className="grid grid-cols-2 gap-3 sm:grid-cols-4">
                <div className="rounded-md border border-border bg-muted/30 p-3">
                  <dt className="text-xs text-muted-foreground">Positions published</dt>
                  <dd className="mt-1 font-mono text-lg font-semibold tabular-nums">
                    {formatInteger(latest?.positionsPublishedTotal ?? 0)}
                  </dd>
                </div>
                <div className="rounded-md border border-border bg-muted/30 p-3">
                  <dt className="text-xs text-muted-foreground">Pages published</dt>
                  <dd className="mt-1 font-mono text-lg font-semibold tabular-nums">
                    {formatInteger(latest?.pagesPublishedTotal ?? 0)}
                  </dd>
                </div>
                <div className="rounded-md border border-border bg-muted/30 p-3">
                  <dt className="text-xs text-muted-foreground">Entries buffered</dt>
                  <dd className="mt-1 font-mono text-lg font-semibold tabular-nums">
                    {formatInteger(latest?.entriesBufferedTotal ?? 0)}
                  </dd>
                </div>
                <div className="rounded-md border border-border bg-muted/30 p-3">
                  <dt className="text-xs text-muted-foreground">Documents buffered</dt>
                  <dd className="mt-1 font-mono text-lg font-semibold tabular-nums">
                    {formatInteger(latest?.documentsBufferedTotal ?? 0)}
                  </dd>
                </div>
              </dl>

              <div className="grid gap-4 lg:grid-cols-2">
                <SvgLineChart
                  title="Content stream publish rate"
                  unit="/s"
                  points={buffer.points.map((p) => ({
                    timestampMs: p.timestampMs,
                    values: {
                      positions: p.positionsPublishedRate,
                      pages: p.pagesPublishedRate,
                    },
                  }))}
                  series={[
                    { key: 'positions', label: 'Positions', strokeClass: 'stroke-emerald-600 dark:stroke-emerald-400' },
                    {
                      key: 'pages',
                      label: 'Pages',
                      strokeClass: 'stroke-sky-600 dark:stroke-sky-400',
                      dashArray: '6 3',
                    },
                  ]}
                  valueFormatter={formatRate}
                />

                <SvgLineChart
                  title="Position write duration percentiles"
                  subtitle="Content stream position publish latency"
                  unit="ms"
                  points={buffer.points.map((p) => ({
                    timestampMs: p.timestampMs,
                    values: {
                      p50: p.positionWriteP50Ms,
                      p95: p.positionWriteP95Ms,
                      p99: p.positionWriteP99Ms,
                    },
                  }))}
                  series={[
                    { key: 'p50', label: 'p50', strokeClass: 'stroke-sky-600 dark:stroke-sky-400' },
                    {
                      key: 'p95',
                      label: 'p95',
                      strokeClass: 'stroke-amber-600 dark:stroke-amber-400',
                      dashArray: '6 3',
                    },
                    {
                      key: 'p99',
                      label: 'p99',
                      strokeClass: 'stroke-rose-600 dark:stroke-rose-400',
                      dashArray: '2 3',
                    },
                  ]}
                  valueFormatter={formatMs}
                />
              </div>

              <SvgLineChart
                title="Page write duration percentiles"
                subtitle="Content stream pagination page publish latency"
                unit="ms"
                points={buffer.points.map((p) => ({
                  timestampMs: p.timestampMs,
                  values: {
                    p50: p.pageWriteP50Ms,
                    p95: p.pageWriteP95Ms,
                    p99: p.pageWriteP99Ms,
                  },
                }))}
                series={[
                  { key: 'p50', label: 'p50', strokeClass: 'stroke-sky-600 dark:stroke-sky-400' },
                  {
                    key: 'p95',
                    label: 'p95',
                    strokeClass: 'stroke-amber-600 dark:stroke-amber-400',
                    dashArray: '6 3',
                  },
                  {
                    key: 'p99',
                    label: 'p99',
                    strokeClass: 'stroke-rose-600 dark:stroke-rose-400',
                    dashArray: '2 3',
                  },
                ]}
                valueFormatter={formatMs}
              />
            </CardContent>
          </Card>
          </section>

          {/* 5. Host limiter */}
          <section aria-label="Host limiter metrics">
          <Card>
            <CardHeader>
              <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
                <div className="space-y-1">
                  <CardTitle>Host limiter</CardTitle>
                  <CardDescription>
                    Per-host concurrency limit, in-flight requests, spacing, events, and budget units.
                  </CardDescription>
                </div>

                {buffer.hostNames.length > 1 ? (
                  <label className="flex items-center gap-2 text-xs text-muted-foreground">
                    <span>Chart host</span>
                    <select
                      aria-label="Select host for chart"
                      value={activeHost}
                      onChange={(e) => setSelectedHost(e.target.value)}
                      className="h-8 rounded-md border border-input bg-card px-2 font-mono text-xs text-foreground"
                    >
                      {buffer.hostNames.map((host) => (
                        <option key={host} value={host}>
                          {host}
                        </option>
                      ))}
                    </select>
                  </label>
                ) : activeHost ? (
                  <Badge variant="outline" className="w-fit font-mono">
                    {activeHost}
                  </Badge>
                ) : null}
              </div>
            </CardHeader>
            <CardContent className="space-y-4">
              {activeHost ? (
                <div className="grid gap-4 lg:grid-cols-2">
                  <SvgLineChart
                    title={`Limit & in-flight (${activeHost})`}
                    points={buffer.points.map((p) => ({
                      timestampMs: p.timestampMs,
                      values: {
                        limit: p.hosts[activeHost]?.limit ?? null,
                        inFlight: p.hosts[activeHost]?.inFlight ?? null,
                      },
                    }))}
                    series={[
                      { key: 'limit', label: 'Limit', strokeClass: 'stroke-sky-600 dark:stroke-sky-400' },
                      {
                        key: 'inFlight',
                        label: 'In flight',
                        strokeClass: 'stroke-emerald-600 dark:stroke-emerald-400',
                        dashArray: '6 3',
                      },
                    ]}
                    valueFormatter={formatInteger}
                  />

                  <SvgLineChart
                    title={`Spacing (${activeHost})`}
                    unit="s"
                    points={buffer.points.map((p) => ({
                      timestampMs: p.timestampMs,
                      values: {
                        spacing: p.hosts[activeHost]?.spacingSeconds ?? null,
                      },
                    }))}
                    series={[
                      { key: 'spacing', label: 'Spacing', strokeClass: 'stroke-violet-600 dark:stroke-violet-400' },
                    ]}
                    valueFormatter={formatRate}
                  />
                </div>
              ) : (
                <p className="text-sm text-muted-foreground">No host limiter gauges reported yet.</p>
              )}

              {hostSnapshots.length > 0 ? (
                <Table>
                  <TableHeader>
                    <TableRow>
                      <TableHead>Host</TableHead>
                      <TableHead>Limit</TableHead>
                      <TableHead>In flight</TableHead>
                      <TableHead>Spacing</TableHead>
                      <TableHead>Pauses</TableHead>
                      <TableHead>Blocks</TableHead>
                      <TableHead>Cuts</TableHead>
                      <TableHead>Retries refused</TableHead>
                      <TableHead>Budget waits</TableHead>
                    </TableRow>
                  </TableHeader>
                  <TableBody>
                    {hostSnapshots.map((h) => (
                      <TableRow key={h.host}>
                        <TableCell className="font-mono text-xs font-medium">{h.host}</TableCell>
                        <TableCell className="font-mono tabular-nums">{formatInteger(h.limit)}</TableCell>
                        <TableCell className="font-mono tabular-nums">{formatInteger(h.inFlight)}</TableCell>
                        <TableCell className="font-mono tabular-nums">{h.spacingSeconds.toFixed(2)} s</TableCell>
                        <TableCell className="font-mono tabular-nums">{formatInteger(h.pausesTotal)}</TableCell>
                        <TableCell className="font-mono tabular-nums">{formatInteger(h.blocksTotal)}</TableCell>
                        <TableCell className="font-mono tabular-nums">{formatInteger(h.cutsTotal)}</TableCell>
                        <TableCell className="font-mono tabular-nums">{formatInteger(h.retryRefusedTotal)}</TableCell>
                        <TableCell className="font-mono tabular-nums">{formatInteger(h.budgetWaitTotal)}</TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              ) : null}

              {allHostBudgets.length > 0 ? (
                <div className="space-y-1.5">
                  <h3 className="text-xs font-semibold uppercase tracking-wide text-muted-foreground">
                    Host budget units
                  </h3>
                  <Table>
                    <TableHeader>
                      <TableRow>
                        <TableHead>Host</TableHead>
                        <TableHead>Window</TableHead>
                        <TableHead>Units</TableHead>
                        <TableHead>Left</TableHead>
                        <TableHead>Spent total</TableHead>
                      </TableRow>
                    </TableHeader>
                    <TableBody>
                      {allHostBudgets.map((b) => (
                        <TableRow key={`${b.host}-${b.window}`}>
                          <TableCell className="font-mono text-xs font-medium">{b.host}</TableCell>
                          <TableCell className="font-mono text-xs">{b.window}</TableCell>
                          <TableCell className="font-mono tabular-nums">{formatInteger(b.units)}</TableCell>
                          <TableCell className="font-mono tabular-nums">{formatInteger(b.left)}</TableCell>
                          <TableCell className="font-mono tabular-nums">{formatInteger(b.spentTotal)}</TableCell>
                        </TableRow>
                      ))}
                    </TableBody>
                  </Table>
                </div>
              ) : null}
            </CardContent>
          </Card>
          </section>
        </div>
      )}
    </div>
  )
}
