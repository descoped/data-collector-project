import { useQuery } from '@tanstack/react-query'
import { Link } from '@tanstack/react-router'
import { Server } from 'lucide-react'
import { healthQueryOptions, POLL_MS } from '@/api/queries'
import { DcApiError } from '@/api/types'
import { StatePanel } from '@/components/shared/StatePanel'
import { StatusBadge } from '@/components/shared/StatusBadge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { CredentialBindingsCard } from './CredentialBindingsCard'
import { DeepHealthTabs } from './DeepHealthTabs'
import { HostStateStoreCard } from './HostStateStoreCard'
import { ModulesTable } from './ModulesTable'

export function ServerPage() {
  const healthQuery = useQuery(healthQueryOptions(undefined, POLL_MS.healthIdle))

  if (healthQuery.isLoading && !healthQuery.data) {
    return (
      <div className="space-y-4">
        <div className="eyebrow">Operate</div>
        <h1 className="text-2xl font-semibold tracking-tight">Server</h1>
        <StatePanel
          variant="loading"
          title="Loading server health"
          description="Reading host-state store, modules, and runtime state from dc."
        />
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
        <div className="eyebrow">Operate</div>
        <h1 className="text-2xl font-semibold tracking-tight">Server</h1>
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

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="min-w-0">
          <div className="eyebrow">Operate</div>
          <h1 className="text-2xl font-semibold tracking-tight">Server</h1>
          <p className="mt-1.5 max-w-[65ch] text-ink-muted">
            The server itself: its store of host state, the modules it loaded, where each credential may go, and its
            diagnostics.
          </p>
        </div>
        <div className="flex items-center gap-3">
          <Link to="/server/topics" className="text-sm text-accent-foreground underline underline-offset-2">
            Topic maintenance
          </Link>
          <StatusBadge tone={isUp ? 'success' : 'danger'} label={isUp ? 'UP' : health?.status || 'DOWN'} />
        </div>
      </div>

      {/* Application summary */}
      {health?.application ? (
        <Card>
          <CardHeader className="pb-2">
            <CardTitle className="flex items-center gap-2 text-base">
              <Server className="h-4 w-4 text-primary" aria-hidden="true" />
              <span>Application</span>
            </CardTitle>
            <CardDescription>Server instance listening address and uptime.</CardDescription>
          </CardHeader>
          <CardContent>
            <dl className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-4">
              <div>
                <dt className="text-xs font-medium text-muted-foreground">Host</dt>
                <dd className="mt-0.5 font-mono text-sm font-medium break-all">
                  {health.application.host}:{health.application.port}
                </dd>
              </div>
              <div>
                <dt className="text-xs font-medium text-muted-foreground">Uptime</dt>
                <dd className="mt-0.5 font-mono text-sm font-medium">{health.application.uptime}</dd>
              </div>
              <div>
                <dt className="text-xs font-medium text-muted-foreground">Running since</dt>
                <dd className="mt-0.5 font-mono text-xs break-all text-muted-foreground">
                  {health.application.since}
                </dd>
              </div>
              <div>
                <dt className="text-xs font-medium text-muted-foreground">Server clock</dt>
                <dd className="mt-0.5 font-mono text-xs break-all text-muted-foreground">
                  {health.application.now}
                </dd>
              </div>
            </dl>
          </CardContent>
        </Card>
      ) : null}

      {/* Host-state store card (FR-29) */}
      <HostStateStoreCard store={health?.['host-state-store']} />

      {/* Credential bindings card (FR-35) */}
      <CredentialBindingsCard />

      {/* Modules table (FR-29) */}
      <ModulesTable modules={health?.modules} />

      {/* Deep health tabs (FR-34) */}
      <DeepHealthTabs />
    </div>
  )
}
