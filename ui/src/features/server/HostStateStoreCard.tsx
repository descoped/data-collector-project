import { ShieldAlert } from 'lucide-react'
import type { HostStateStoreHealth } from '@/api/types'
import { StatePanel } from '@/components/shared/StatePanel'
import { StatusBadge } from '@/components/shared/StatusBadge'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { cn } from '@/lib/cn'

export interface HostStateStoreCardProps {
  store: HostStateStoreHealth | undefined
}

export function HostStateStoreCard({ store }: HostStateStoreCardProps) {
  if (!store) {
    return (
      <Card>
        <CardHeader>
          <CardTitle className="flex items-center gap-2">
            <ShieldAlert className="h-4 w-4 text-primary" aria-hidden="true" />
            <span>Host-state store</span>
          </CardTitle>
          <CardDescription>Where the host limiter stores per-host state and shared leases.</CardDescription>
        </CardHeader>
        <CardContent>
          <StatePanel
            variant="empty"
            title="Host state store not reported"
            description="The server did not include a host-state-store section in /health."
          />
        </CardContent>
      </Card>
    )
  }

  const unreachable = store.reachable === false
  const hasFallback = store.fallback > 0

  return (
    <Card
      data-testid="host-state-store-card"
      data-reachable={String(store.reachable)}
      className={cn(
        'min-w-0',
        unreachable &&
          'border-red-700/70 bg-red-50/80 text-red-950 dark:border-red-400/70 dark:bg-red-950/50 dark:text-red-50',
      )}
    >
      <CardHeader className="pb-3">
        <CardTitle className="flex flex-wrap items-center justify-between gap-2">
          <span className="flex items-center gap-2">
            <ShieldAlert
              className={cn('h-4 w-4 shrink-0', unreachable ? 'text-red-700 dark:text-red-300' : 'text-primary')}
              aria-hidden="true"
            />
            <span>Host-state store</span>
          </span>
          <StatusBadge
            tone={unreachable ? 'danger' : 'success'}
            label={unreachable ? 'Unreachable' : 'Reachable'}
          />
        </CardTitle>
        <CardDescription className={cn(unreachable && 'text-red-900 dark:text-red-200')}>
          Store backing the host limiter and shared leases across instances.
        </CardDescription>
      </CardHeader>
      <CardContent className="space-y-4">
        {unreachable ? (
          <div
            role="alert"
            className="rounded-md border border-red-700/50 bg-red-100/80 px-3 py-2 text-sm font-medium text-red-950 dark:border-red-400/50 dark:bg-red-950/80 dark:text-red-100"
          >
            Host state store is unreachable. Affected hosts are limited to the safe fallback share (one request at a time).
          </div>
        ) : null}

        <dl className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-4">
          <div className="rounded-md border border-border/70 bg-background/70 p-3">
            <dt className="text-xs font-medium text-muted-foreground">Store</dt>
            <dd className="mt-1 font-mono text-sm font-semibold">{store.store || '—'}</dd>
          </div>
          <div className="rounded-md border border-border/70 bg-background/70 p-3">
            <dt className="text-xs font-medium text-muted-foreground">Tracked hosts</dt>
            <dd className="mt-1 font-mono text-sm font-semibold">
              {store.hosts < 0 ? 'Not countable' : store.hosts.toLocaleString()}
            </dd>
          </div>
          <div className="rounded-md border border-border/70 bg-background/70 p-3">
            <dt className="text-xs font-medium text-muted-foreground">Store failures</dt>
            <dd className="mt-1 flex items-center gap-2 font-mono text-sm font-semibold">
              <span>{store.failures.toLocaleString()}</span>
              {store.failures > 0 ? <StatusBadge tone="warning" label="Errors logged" /> : null}
            </dd>
          </div>
          <div className="rounded-md border border-border/70 bg-background/70 p-3">
            <dt className="text-xs font-medium text-muted-foreground">Mode</dt>
            <dd className="mt-1 text-sm font-semibold">{store.shared ? 'Shared' : 'Local'}</dd>
          </div>
          <div className="rounded-md border border-border/70 bg-background/70 p-3">
            <dt className="text-xs font-medium text-muted-foreground">Reachable</dt>
            <dd className="mt-1 text-sm font-semibold">{store.reachable ? 'Yes (reachable)' : 'No (unreachable)'}</dd>
          </div>
          <div className="rounded-md border border-border/70 bg-background/70 p-3">
            <dt className="text-xs font-medium text-muted-foreground">Hosts in fallback</dt>
            <dd className="mt-1 flex items-center gap-2 font-mono text-sm font-semibold">
              <span>{store.fallback.toLocaleString()}</span>
              {hasFallback ? <StatusBadge tone="warning" label="Fallback active" /> : null}
            </dd>
          </div>
          <div className="rounded-md border border-border/70 bg-background/70 p-3 sm:col-span-2">
            <dt className="text-xs font-medium text-muted-foreground">Egress</dt>
            <dd className="mt-1 font-mono text-sm font-semibold break-all">
              {store.egress?.trim() ? store.egress : 'None configured'}
            </dd>
          </div>
        </dl>
      </CardContent>
    </Card>
  )
}
