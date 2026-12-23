import { Ban, Database, PauseCircle, ShieldOff, Sparkles } from 'lucide-react'
import type { HostLimitStatus } from '@/api/types'
import { PauseBadge, StatusBadge } from '@/components/shared/StatusBadge'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { aiStore, useAiAvailability } from '@/features/ai-assistant'
import { cn } from '@/lib/cn'
import { BudgetSection } from './BudgetSection'
import {
  computeRemainingMs,
  formatCountdownPrecise,
  formatSpacingMs,
  hasActiveBlockOrHold,
  hasActiveHold,
} from './hosts-utils'
import { SharedStoreSection } from './SharedStoreSection'

export interface HostCardProps {
  host: HostLimitStatus
  elapsedMs: number
  clearing: boolean
  onRequestClear: (host: HostLimitStatus) => void
}

export function HostCard({ host, elapsedMs, clearing, onRequestClear }: HostCardProps) {
  const { available: aiAvailable } = useAiAvailability()
  const pauseRemainingMs = computeRemainingMs(host.pauseMillis, elapsedMs)
  const blockRemainingMs = computeRemainingMs(host.block?.endsInMillis, elapsedMs)
  const isPaused = host.pauseMillis > 0 && pauseRemainingMs > 0
  const isBlocked = host.block !== null
  const isHeld = hasActiveHold(host)
  const canClear = hasActiveBlockOrHold(host)
  const inFlightPct = host.limit > 0 ? Math.min(100, Math.round((host.inFlight / host.limit) * 100)) : 0

  const clearButtonLabel = isBlocked ? 'Clear block' : isHeld ? 'Clear hold' : 'Clear block'

  return (
    <section aria-label={`Host ${host.host}`}>
      <Card>
      <CardHeader className="gap-3 pb-4">
        <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
          <div className="min-w-0 space-y-2">
            <div className="flex flex-wrap items-center gap-2">
              <CardTitle className="break-all font-mono text-base">{host.host}</CardTitle>
              {host.stored ? (
                <Badge variant="outline" className="gap-1">
                  <Database className="h-3 w-3 shrink-0" aria-hidden="true" />
                  <span>Stored</span>
                </Badge>
              ) : null}
              {host.shared ? <Badge variant="info">Shared</Badge> : null}
            </div>

            <div className="flex flex-wrap items-center gap-2">
              {isBlocked && host.block ? (
                <>
                  <StatusBadge
                    tone="danger"
                    label={`${host.block.why} · ${formatCountdownPrecise(blockRemainingMs)}`}
                  />
                  <Badge variant="danger">
                    {host.block.count === 1 ? '1 block' : `${host.block.count} blocks`}
                  </Badge>
                </>
              ) : null}
              {isPaused ? <PauseBadge label={`Paused ${formatCountdownPrecise(pauseRemainingMs)}`} /> : null}
              {isHeld ? <StatusBadge tone="warning" label="Budget held" /> : null}
              {!isBlocked && !isPaused && !isHeld ? (
                <StatusBadge tone={host.stored ? 'neutral' : 'success'} label={host.stored ? 'Stored only' : 'Open'} />
              ) : null}
            </div>
          </div>

          <div className="flex flex-wrap items-center gap-2 shrink-0">
            {aiAvailable && (isBlocked || isPaused || isHeld) ? (
              <Button
                type="button"
                variant="outline"
                size="sm"
                onClick={() =>
                  aiStore.openWithPrompt({
                    prompt: `Inspect host limits for ${host.host}, explain why it is currently restricted, and suggest any specification limits adjustments.`,
                    contextOverride: { hostName: host.host },
                  })
                }
              >
                <Sparkles className="h-4 w-4 text-primary shrink-0" aria-hidden="true" />
                <span>Explain with AI</span>
              </Button>
            ) : null}
            <Button
              type="button"
              variant={canClear ? 'destructive' : 'outline'}
              size="sm"
              disabled={!canClear || clearing}
              onClick={() => onRequestClear(host)}
              aria-label={`${clearButtonLabel} for ${host.host}`}
            >
              <ShieldOff className="h-4 w-4 shrink-0" aria-hidden="true" />
              <span>{clearButtonLabel}</span>
            </Button>
          </div>
        </div>
      </CardHeader>

      <CardContent className="space-y-4">
        {isBlocked && host.block ? (
          <div
            role="alert"
            className="flex items-start gap-2 rounded-md border border-red-700/40 bg-red-50 p-3 text-sm text-red-950 dark:border-red-400/40 dark:bg-red-950/40 dark:text-red-100"
          >
            <Ban className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
            <p>
              Requests to <span className="font-mono font-semibold">{host.host}</span> are{' '}
              <span className="font-semibold">{host.block.why}</span> for{' '}
              <span className="font-mono font-semibold tabular-nums">{formatCountdownPrecise(blockRemainingMs)}</span>{' '}
              (block count: <span className="font-mono font-semibold">{host.block.count}</span>).
            </p>
          </div>
        ) : null}

        {isPaused ? (
          <div
            role="status"
            className="flex items-start gap-2 rounded-md border border-amber-700/40 bg-amber-50 p-3 text-sm text-amber-950 dark:border-amber-400/40 dark:bg-amber-950/40 dark:text-amber-100"
          >
            <PauseCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
            <p>
              Host paused by <span className="font-mono">Retry-After</span> for{' '}
              <span className="font-mono font-semibold tabular-nums">{formatCountdownPrecise(pauseRemainingMs)}</span>.
            </p>
          </div>
        ) : null}

        <dl className="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-6">
          <div className="rounded-md border border-border bg-muted/30 p-3">
            <dt className="text-xs text-muted-foreground">Limit</dt>
            <dd className="mt-1">
              <div className="font-mono text-lg font-semibold tabular-nums">{host.limit}</div>
              <div className="text-xs text-muted-foreground">concurrent requests</div>
            </dd>
          </div>

          <div className="rounded-md border border-border bg-muted/30 p-3">
            <dt className="text-xs text-muted-foreground">In flight</dt>
            <dd className="mt-1">
              <div className="font-mono text-lg font-semibold tabular-nums">{host.inFlight}</div>
              <div className="mt-1.5 h-1.5 w-full overflow-hidden rounded-full bg-muted" aria-hidden="true">
                <div
                  className={cn(
                    'h-full rounded-full transition-all',
                    host.limit > 0 && host.inFlight >= host.limit ? 'bg-amber-600 dark:bg-amber-400' : 'bg-primary',
                  )}
                  style={{ width: `${inFlightPct}%` }}
                />
              </div>
            </dd>
          </div>

          <div className="rounded-md border border-border bg-muted/30 p-3">
            <dt className="text-xs text-muted-foreground">Waiting</dt>
            <dd className="mt-1">
              <div className="font-mono text-lg font-semibold tabular-nums">{host.waiting}</div>
              <div className="text-xs text-muted-foreground">queued</div>
            </dd>
          </div>

          <div className="rounded-md border border-border bg-muted/30 p-3">
            <dt className="text-xs text-muted-foreground">Spacing</dt>
            <dd className="mt-1">
              <div className="font-mono text-lg font-semibold tabular-nums">{formatSpacingMs(host.spacingMillis)}</div>
              <div className="text-xs text-muted-foreground">between starts</div>
            </dd>
          </div>

          <div className="rounded-md border border-border bg-muted/30 p-3">
            <dt className="text-xs text-muted-foreground">Ceiling</dt>
            <dd className="mt-1">
              <div className="font-mono text-lg font-semibold tabular-nums">
                {host.ceiling !== null ? host.ceiling : 'None'}
              </div>
              <div className="text-xs text-muted-foreground">after block</div>
            </dd>
          </div>

          <div className="rounded-md border border-border bg-muted/30 p-3">
            <dt className="text-xs text-muted-foreground">Tasks</dt>
            <dd className="mt-1">
              <div className="font-mono text-lg font-semibold tabular-nums">{host.tasks}</div>
              <div
                className={cn(
                  'text-xs tabular-nums',
                  host.tasksEnded > 0 ? 'font-medium text-red-700 dark:text-red-300' : 'text-muted-foreground',
                )}
              >
                {host.tasksEnded} ended
              </div>
            </dd>
          </div>
        </dl>

        <BudgetSection hostName={host.host} budgets={host.budgets} elapsedMs={elapsedMs} />
        <SharedStoreSection host={host} elapsedMs={elapsedMs} />
      </CardContent>
    </Card>
    </section>
  )
}
