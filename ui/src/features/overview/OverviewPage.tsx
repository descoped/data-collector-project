import { Link } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import { ArrowRight, Code2, Database, ListChecks, PlayCircle, ShieldAlert } from 'lucide-react'
import {
  healthAliveQueryOptions,
  healthQueryOptions,
  healthReadyQueryOptions,
  POLL_MS,
  tasksQueryOptions,
} from '@/api/queries'
import { DcApiError } from '@/api/types'
import { StatePanel } from '@/components/shared/StatePanel'
import { StatusBadge } from '@/components/shared/StatusBadge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'

export function OverviewPage() {
  const healthQuery = useQuery(healthQueryOptions(undefined, POLL_MS.healthActive))
  const aliveQuery = useQuery(healthAliveQueryOptions(POLL_MS.healthActive))
  const readyQuery = useQuery(healthReadyQueryOptions(POLL_MS.healthActive))
  const tasksQuery = useQuery(tasksQueryOptions(POLL_MS.healthActive))

  if (healthQuery.isLoading && !healthQuery.data) {
    return (
      <div className="space-y-4">
        <h1 className="text-2xl font-bold tracking-tight">Overview</h1>
        <StatePanel variant="loading" title="Loading server status" description="Reading health and task state from dc." />
      </div>
    )
  }

  if (healthQuery.isError) {
    const message =
      healthQuery.error instanceof DcApiError
        ? healthQuery.error.message
        : 'Server not reachable. Check that dc is running.'
    return (
      <div className="space-y-4">
        <h1 className="text-2xl font-bold tracking-tight">Overview</h1>
        <StatePanel
          variant="error"
          title="Server not reachable"
          description={message}
          action={
            <Button type="button" variant="outline" size="sm" onClick={() => void healthQuery.refetch()}>
              Retry
            </Button>
          }
        />
      </div>
    )
  }

  const health = healthQuery.data
  const isUp = health?.status === 'UP'
  const isAlive = aliveQuery.data?.ok ?? false
  const isReady = readyQuery.data?.ok ?? false
  const runningTasks = tasksQuery.data ?? []
  const historyCount = health?.['worker-history']?.length ?? 0
  const store = health?.['host-state-store']

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-bold tracking-tight">Overview</h1>
          <p className="text-sm text-muted-foreground">
            Server readiness, active tasks, and host-state health at a glance.
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <Button asChild size="sm">
            <Link to="/editor">
              <Code2 className="h-4 w-4" aria-hidden="true" />
              <span>Open editor</span>
            </Link>
          </Button>
          <Button asChild variant="outline" size="sm">
            <Link to="/demo">
              <PlayCircle className="h-4 w-4" aria-hidden="true" />
              <span>Acme demo</span>
            </Link>
          </Button>
        </div>
      </div>

      {/* Status lamps (FR-02) */}
      <div className="grid gap-4 sm:grid-cols-3">
        <Card>
          <CardHeader className="pb-2">
            <CardDescription>Server status</CardDescription>
            <CardTitle className="flex items-center justify-between">
              <span className="text-xl font-bold">{health?.status ?? 'UNKNOWN'}</span>
              <StatusBadge tone={isUp ? 'success' : 'danger'} label={isUp ? 'UP' : 'DOWN'} />
            </CardTitle>
          </CardHeader>
          <CardContent className="text-xs text-muted-foreground">
            {health?.application ? (
              <span>
                {health.application.host}:{health.application.port} · up {health.application.uptime}
              </span>
            ) : (
              <span>Application details unavailable</span>
            )}
          </CardContent>
        </Card>

        <Card>
          <CardHeader className="pb-2">
            <CardDescription>Liveness probe</CardDescription>
            <CardTitle className="flex items-center justify-between">
              <span className="text-xl font-bold">Alive</span>
              <StatusBadge
                tone={aliveQuery.isError ? 'danger' : isAlive ? 'success' : 'danger'}
                label={aliveQuery.isError ? 'Not alive' : isAlive ? 'Alive' : 'Not alive'}
              />
            </CardTitle>
          </CardHeader>
          <CardContent className="text-xs text-muted-foreground">
            Polls <code className="font-mono">GET /health/alive</code>
          </CardContent>
        </Card>

        <Card>
          <CardHeader className="pb-2">
            <CardDescription>Readiness probe</CardDescription>
            <CardTitle className="flex items-center justify-between">
              <span className="text-xl font-bold">Ready</span>
              <StatusBadge
                tone={readyQuery.isError ? 'danger' : isReady ? 'success' : 'danger'}
                label={readyQuery.isError ? 'Not ready' : isReady ? 'Ready' : 'Not ready'}
              />
            </CardTitle>
          </CardHeader>
          <CardContent className="text-xs text-muted-foreground">
            Polls <code className="font-mono">GET /health/ready</code>
          </CardContent>
        </Card>
      </div>

      {/* Operational summary */}
      <div className="grid gap-4 md:grid-cols-2">
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2">
              <ListChecks className="h-4 w-4 text-primary" aria-hidden="true" />
              <span>Tasks</span>
            </CardTitle>
            <CardDescription>
              {runningTasks.length === 0
                ? 'No task is running right now.'
                : `${runningTasks.length} task${runningTasks.length === 1 ? '' : 's'} running now.`}
            </CardDescription>
          </CardHeader>
          <CardContent className="flex items-center justify-between">
            <div className="text-sm text-muted-foreground">{historyCount} ended in server history</div>
            <Button asChild variant="outline" size="sm">
              <Link to="/tasks">
                <span>View tasks</span>
                <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
              </Link>
            </Button>
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2">
              <ShieldAlert className="h-4 w-4 text-primary" aria-hidden="true" />
              <span>Host-state store</span>
            </CardTitle>
            <CardDescription>
              {store
                ? `Store: ${store.store} · ${store.hosts} tracked host${store.hosts === 1 ? '' : 's'}`
                : 'No host-state store summary reported.'}
            </CardDescription>
          </CardHeader>
          <CardContent className="flex items-center justify-between">
            <StatusBadge
              tone={store?.reachable === false ? 'danger' : 'success'}
              label={store?.reachable === false ? 'Unreachable' : 'Reachable'}
            />
            <Button asChild variant="outline" size="sm">
              <Link to="/hosts">
                <span>View hosts</span>
                <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
              </Link>
            </Button>
          </CardContent>
        </Card>
      </div>

      <Card>
        <CardHeader>
          <CardTitle className="flex items-center gap-2">
            <Database className="h-4 w-4 text-primary" aria-hidden="true" />
            <span>Quick actions</span>
          </CardTitle>
        </CardHeader>
        <CardContent className="flex flex-wrap gap-2">
          <Button asChild variant="outline" size="sm">
            <Link to="/editor">Write or check a specification</Link>
          </Button>
          <Button asChild variant="outline" size="sm">
            <Link to="/topics">Check topic integrity</Link>
          </Button>
          <Button asChild variant="outline" size="sm">
            <Link to="/language">Browse language reference</Link>
          </Button>
          <Button asChild variant="outline" size="sm">
            <Link to="/server">Inspect server health</Link>
          </Button>
        </CardContent>
      </Card>
    </div>
  )
}
