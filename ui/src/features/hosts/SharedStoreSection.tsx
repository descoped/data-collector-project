import { AlertTriangle } from 'lucide-react'
import type { HostLimitStatus } from '@/api/types'
import { StatusBadge } from '@/components/shared/StatusBadge'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { computeRemainingMs, formatAgeMs, formatCountdownPrecise, hasSharedStoreInfo } from './hosts-utils'

export interface SharedStoreSectionProps {
  host: HostLimitStatus
  elapsedMs: number
}

export function SharedStoreSection({ host, elapsedMs }: SharedStoreSectionProps) {
  if (!hasSharedStoreInfo(host)) return null

  const budgetsWithAllotment = host.budgets.filter((b) => b.allotment !== null)
  const budgetsWithStore = host.budgets.filter((b) => b.store !== null)

  return (
    <section
      aria-label={`Shared store state for ${host.host}`}
      className="space-y-3 rounded-md border border-border bg-muted/30 p-3.5"
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 className="text-xs font-semibold uppercase tracking-wide text-muted-foreground">Shared host-state store</h3>
        <div className="flex flex-wrap items-center gap-2">
          {host.fallback ? <StatusBadge tone="warning" label="One request at a time" /> : null}
          {host.storeRead === true ? (
            <StatusBadge tone="success" label="Store readable" />
          ) : host.storeRead === false ? (
            <StatusBadge tone="warning" label="Store unreadable" />
          ) : null}
        </div>
      </div>

      {host.fallback ? (
        <div
          role="alert"
          className="flex items-start gap-2 rounded-md border border-amber-700/40 bg-amber-50 p-3 text-sm text-amber-950 dark:border-amber-400/40 dark:bg-amber-950/50 dark:text-amber-100"
        >
          <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <div className="space-y-0.5">
            <p className="font-semibold">Fallback share active</p>
            <p className="text-xs text-amber-900 dark:text-amber-200">
              The shared store cannot be reached. dc is holding this host to the safe share until the store recovers.
            </p>
          </div>
        </div>
      ) : null}

      {host.storeRead === false ? (
        <div
          role="alert"
          className="flex items-start gap-2 rounded-md border border-amber-700/40 bg-amber-50 p-3 text-sm text-amber-950 dark:border-amber-400/40 dark:bg-amber-950/50 dark:text-amber-100"
        >
          <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <div className="space-y-0.5">
            <p className="font-semibold">Shared store could not be read</p>
            <p className="text-xs text-amber-900 dark:text-amber-200">
              Showing what this instance holds locally; shared budget counts are unavailable until the next successful
              read.
            </p>
          </div>
        </div>
      ) : null}

      <dl className="grid grid-cols-2 gap-3 text-sm sm:grid-cols-4">
        <div className="rounded-md border border-border bg-card p-2.5">
          <dt className="text-xs text-muted-foreground">Instances</dt>
          <dd className="mt-0.5 font-mono text-base font-semibold tabular-nums">{host.instances}</dd>
        </div>
        <div className="rounded-md border border-border bg-card p-2.5">
          <dt className="text-xs text-muted-foreground">Share</dt>
          <dd className="mt-0.5 font-mono text-base font-semibold tabular-nums">
            {host.share !== null ? host.share : '—'}
          </dd>
        </div>
        <div className="rounded-md border border-border bg-card p-2.5">
          <dt className="text-xs text-muted-foreground">Egress</dt>
          <dd className="mt-0.5 break-all font-mono text-sm font-medium">{host.egress ?? 'Default'}</dd>
        </div>
        <div className="rounded-md border border-border bg-card p-2.5">
          <dt className="text-xs text-muted-foreground">Store read</dt>
          <dd className="mt-0.5 text-sm font-medium">
            {host.storeRead === true ? 'Readable' : host.storeRead === false ? 'Failed' : 'Not read'}
          </dd>
        </div>
      </dl>

      {budgetsWithAllotment.length > 0 ? (
        <div className="space-y-1.5">
          <h4 className="text-xs font-semibold text-muted-foreground">Instance allotments</h4>
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Window</TableHead>
                <TableHead>Granted</TableHead>
                <TableHead>Spent</TableHead>
                <TableHead>Left</TableHead>
                <TableHead>Renewed</TableHead>
                <TableHead>Expires in</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {budgetsWithAllotment.map((budget, index) => {
                const allotment = budget.allotment!
                const expiresMs = computeRemainingMs(allotment.expiresInMillis, elapsedMs)
                return (
                  <TableRow key={`allotment-${budget.window}-${index}`}>
                    <TableCell className="whitespace-nowrap font-mono font-medium">{budget.window}</TableCell>
                    <TableCell className="font-mono tabular-nums">{allotment.granted}</TableCell>
                    <TableCell className="font-mono tabular-nums">{allotment.spent}</TableCell>
                    <TableCell className="font-mono tabular-nums">{allotment.left}</TableCell>
                    <TableCell className="whitespace-nowrap text-xs text-muted-foreground">
                      {formatAgeMs(allotment.renewedAgoMillis)}
                    </TableCell>
                    <TableCell className="whitespace-nowrap font-mono tabular-nums">
                      {allotment.expiresInMillis !== null && allotment.expiresInMillis > 0
                        ? formatCountdownPrecise(expiresMs)
                        : '—'}
                    </TableCell>
                  </TableRow>
                )
              })}
            </TableBody>
          </Table>
        </div>
      ) : null}

      {budgetsWithStore.length > 0 ? (
        <div className="space-y-1.5">
          <h4 className="text-xs font-semibold text-muted-foreground">Shared store counts</h4>
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Window</TableHead>
                <TableHead>Counted</TableHead>
                <TableHead>Ended</TableHead>
                <TableHead>Others</TableHead>
                <TableHead>Others granted</TableHead>
                <TableHead>Unallotted</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {budgetsWithStore.map((budget, index) => {
                const store = budget.store!
                return (
                  <TableRow key={`store-${budget.window}-${index}`}>
                    <TableCell className="whitespace-nowrap font-mono font-medium">{budget.window}</TableCell>
                    <TableCell className="font-mono tabular-nums">{store.counted}</TableCell>
                    <TableCell className="font-mono tabular-nums">{store.ended}</TableCell>
                    <TableCell className="font-mono tabular-nums">{store.others}</TableCell>
                    <TableCell className="font-mono tabular-nums">{store.othersGranted}</TableCell>
                    <TableCell className="font-mono tabular-nums">{store.unallotted}</TableCell>
                  </TableRow>
                )
              })}
            </TableBody>
          </Table>
        </div>
      ) : null}
    </section>
  )
}
