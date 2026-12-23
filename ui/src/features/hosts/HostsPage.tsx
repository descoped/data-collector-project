import * as React from 'react'
import { Link } from '@tanstack/react-router'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { AlertCircle, CheckCircle2, RefreshCw } from 'lucide-react'
import { clearHostBlock } from '@/api/endpoints'
import { limitsQueryOptions, POLL_MS, queryKeys, tasksQueryOptions } from '@/api/queries'
import { DcApiError, type HostLimitStatus } from '@/api/types'
import { ConfirmDialog } from '@/components/shared/ConfirmDialog'
import { StatePanel } from '@/components/shared/StatePanel'
import { StatusBadge } from '@/components/shared/StatusBadge'
import { Button } from '@/components/ui/button'
import { cn } from '@/lib/cn'
import { HostCard } from './HostCard'
import { hasActiveCountdowns, mapClearBlockError } from './hosts-utils'

interface ClearFeedback {
  tone: 'success' | 'warning' | 'danger'
  message: string
}

const COUNTDOWN_TICK_MS = 250

export function HostsPage() {
  const queryClient = useQueryClient()
  const [pendingClearHost, setPendingClearHost] = React.useState<HostLimitStatus | null>(null)
  const [feedback, setFeedback] = React.useState<ClearFeedback | null>(null)

  const tasksQuery = useQuery(tasksQueryOptions(POLL_MS.healthActive))
  const runningTaskCount = tasksQuery.data?.length ?? 0
  const limitsIntervalMs = runningTaskCount > 0 ? POLL_MS.limitsActive : POLL_MS.limitsIdle

  const limitsQuery = useQuery(limitsQueryOptions(limitsIntervalMs))
  const hosts = React.useMemo(() => limitsQuery.data ?? [], [limitsQuery.data])

  const shouldTick = hasActiveCountdowns(hosts)
  const [nowMs, setNowMs] = React.useState<number>(() => Date.now())

  React.useEffect(() => {
    if (!shouldTick) return
    const timer = window.setInterval(() => {
      setNowMs(Date.now())
    }, COUNTDOWN_TICK_MS)
    return () => window.clearInterval(timer)
  }, [shouldTick])

  const elapsedMs = limitsQuery.dataUpdatedAt > 0 ? Math.max(0, nowMs - limitsQuery.dataUpdatedAt) : 0

  const clearMutation = useMutation({
    mutationFn: (hostName: string) => clearHostBlock(hostName),
    onSuccess: (updatedHost) => {
      queryClient.setQueryData<HostLimitStatus[]>(queryKeys.limits(), (previous) => {
        if (!previous) return [updatedHost]
        return previous.map((entry) => (entry.host === updatedHost.host ? updatedHost : entry))
      })
      void queryClient.invalidateQueries({ queryKey: queryKeys.limits() })
      setFeedback({
        tone: 'success',
        message: `Cleared block and holds for ${updatedHost.host}.`,
      })
      setPendingClearHost(null)
    },
    onError: (error) => {
      const message = mapClearBlockError(error)
      const isExpectedState =
        error instanceof DcApiError && (error.status === 409 || error.status === 404)
      setFeedback({
        tone: isExpectedState ? 'warning' : 'danger',
        message,
      })
      setPendingClearHost(null)
      void queryClient.invalidateQueries({ queryKey: queryKeys.limits() })
    },
  })

  const handleConfirmClear = () => {
    if (!pendingClearHost) return
    setFeedback(null)
    clearMutation.mutate(pendingClearHost.host)
  }

  const errorMessage =
    limitsQuery.error instanceof Error
      ? limitsQuery.error.message
      : 'Could not read host limits from the server.'

  return (
    <div className="space-y-5">
      <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <div className="space-y-1">
          <div className="eyebrow">Operate</div>
          <h1 className="text-2xl font-semibold tracking-tight">Hosts</h1>
          <p className="mt-1.5 max-w-[65ch] text-ink-muted">
            What the host limiter holds of each host the tasks reach: how many requests at once, the spacing, a pause
            or a block in force, and what is left of each budget.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <StatusBadge
            tone={runningTaskCount > 0 ? 'running' : 'neutral'}
            label={
              runningTaskCount > 0
                ? `Polling 1s (${runningTaskCount} running)`
                : 'Polling 5s (idle)'
            }
          />
          <Button
            type="button"
            variant="outline"
            size="sm"
            onClick={() => {
              void limitsQuery.refetch()
            }}
            disabled={limitsQuery.isFetching}
          >
            <RefreshCw className={cn('h-4 w-4', limitsQuery.isFetching && 'animate-spin')} aria-hidden="true" />
            <span>Refresh</span>
          </Button>
        </div>
      </div>

      {feedback ? (
        <div
          role={feedback.tone === 'success' ? 'status' : 'alert'}
          className={cn(
            'flex items-center justify-between gap-3 rounded-lg border px-4 py-3 text-sm',
            feedback.tone === 'success' &&
              'border-emerald-700/40 bg-emerald-50 text-emerald-950 dark:border-emerald-400/40 dark:bg-emerald-950/40 dark:text-emerald-100',
            feedback.tone === 'warning' &&
              'border-amber-700/40 bg-amber-50 text-amber-950 dark:border-amber-400/40 dark:bg-amber-950/40 dark:text-amber-100',
            feedback.tone === 'danger' &&
              'border-red-700/40 bg-red-50 text-red-950 dark:border-red-400/40 dark:bg-red-950/40 dark:text-red-100',
          )}
        >
          <div className="flex items-center gap-2">
            {feedback.tone === 'success' ? (
              <CheckCircle2 className="h-4 w-4 shrink-0" aria-hidden="true" />
            ) : (
              <AlertCircle className="h-4 w-4 shrink-0" aria-hidden="true" />
            )}
            <span>{feedback.message}</span>
          </div>
          <Button type="button" variant="ghost" size="sm" onClick={() => setFeedback(null)}>
            Dismiss
          </Button>
        </div>
      ) : null}

      {limitsQuery.isLoading ? (
        <StatePanel
          variant="loading"
          title="Loading host limits"
          description="Reading host limiter state from dc."
        />
      ) : limitsQuery.isError ? (
        <StatePanel
          variant="error"
          title="Could not load host limits"
          description={errorMessage}
          action={
            <Button type="button" variant="outline" size="sm" onClick={() => void limitsQuery.refetch()}>
              Try again
            </Button>
          }
        />
      ) : hosts.length === 0 ? (
        <StatePanel
          variant="empty"
          title="No hosts tracked yet"
          description="Start a task to see per-host caps, spacing, pauses, blocks, and budgets."
          action={
            <div className="flex flex-wrap items-center gap-2">
              <Button asChild size="sm">
                <Link to="/author">Open Editor</Link>
              </Button>
              <Button asChild variant="outline" size="sm">
                <Link to="/tasks">View Tasks</Link>
              </Button>
            </div>
          }
        />
      ) : (
        <div className="space-y-4">
          {hosts.map((host) => (
            <HostCard
              key={host.host}
              host={host}
              elapsedMs={elapsedMs}
              clearing={clearMutation.isPending && pendingClearHost?.host === host.host}
              onRequestClear={(target) => {
                setFeedback(null)
                setPendingClearHost(target)
              }}
            />
          ))}
        </div>
      )}

      <ConfirmDialog
        open={pendingClearHost !== null}
        onOpenChange={(open) => {
          if (!open && !clearMutation.isPending) {
            setPendingClearHost(null)
          }
        }}
        title={
          pendingClearHost
            ? `Clear ${pendingClearHost.block ? 'block' : 'hold'} for ${pendingClearHost.host}`
            : 'Clear host block'
        }
        description={
          pendingClearHost ? (
            <>
              <p>
                End the active {pendingClearHost.block ? 'block' : 'budget hold'} for{' '}
                <strong className="font-mono text-foreground">{pendingClearHost.host}</strong> now?
              </p>
              <p>
                The block or hold is cleared in memory and in the host-state store. The next request will probe this
                host at 1 request at a time.
              </p>
            </>
          ) : null
        }
        confirmLabel={pendingClearHost?.block ? 'Clear block' : 'Clear hold'}
        destructive
        busy={clearMutation.isPending}
        onConfirm={handleConfirmClear}
      />
    </div>
  )
}
