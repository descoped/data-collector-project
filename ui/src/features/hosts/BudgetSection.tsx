import type { HostBudget } from '@/api/types'
import { StatusBadge } from '@/components/shared/StatusBadge'
import { Badge } from '@/components/ui/badge'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { cn } from '@/lib/cn'
import { computeRemainingMs, formatCountdownPrecise } from './hosts-utils'

export interface BudgetSectionProps {
  hostName: string
  budgets: HostBudget[]
  elapsedMs: number
}

export function BudgetSection({ hostName, budgets, elapsedMs }: BudgetSectionProps) {
  if (budgets.length === 0) return null

  return (
    <section aria-label={`Budgets for ${hostName}`} className="space-y-2">
      <h3 className="text-xs font-semibold uppercase tracking-wide text-muted-foreground">Budgets</h3>
      <Table>
        <TableHeader>
          <TableRow>
            <TableHead>Window</TableHead>
            <TableHead>Utilization</TableHead>
            <TableHead>Left</TableHead>
            <TableHead>Source left</TableHead>
            <TableHead>Renews in</TableHead>
            <TableHead>Hold</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {budgets.map((budget, index) => {
            const pct = budget.units > 0 ? Math.min(100, Math.round((budget.spent / budget.units) * 100)) : 0
            const isExhausted = budget.left <= 0 && budget.units > 0
            const isHigh = !isExhausted && pct >= 80
            const renewsMs = computeRemainingMs(budget.renewsInMillis, elapsedMs)
            const heldMs = computeRemainingMs(budget.heldForMillis, elapsedMs)

            return (
              <TableRow key={`${budget.window}-${budget.fixed ? 'fixed' : 'sliding'}-${index}`}>
                <TableCell className="whitespace-nowrap">
                  <div className="flex items-center gap-2">
                    <span className="font-mono font-medium">{budget.window}</span>
                    <Badge variant="outline">{budget.fixed ? 'Fixed' : 'Sliding'}</Badge>
                  </div>
                </TableCell>
                <TableCell className="min-w-44">
                  <div className="space-y-1">
                    <div className="flex items-center justify-between gap-2 text-xs tabular-nums">
                      <span>
                        <strong className="font-semibold">{budget.spent}</strong> / {budget.units} units
                      </span>
                      <span
                        className={cn(
                          'font-medium',
                          isExhausted
                            ? 'text-red-700 dark:text-red-300'
                            : isHigh
                              ? 'text-amber-700 dark:text-amber-300'
                              : 'text-muted-foreground',
                        )}
                      >
                        {pct}%{isExhausted ? ' (spent)' : isHigh ? ' (high)' : ''}
                      </span>
                    </div>
                    <div
                      role="progressbar"
                      aria-label={`Budget ${budget.window} utilization for ${hostName}`}
                      aria-valuemin={0}
                      aria-valuemax={budget.units}
                      aria-valuenow={Math.min(budget.spent, budget.units)}
                      className="h-2 w-full overflow-hidden rounded-full bg-muted"
                    >
                      <div
                        className={cn(
                          'h-full rounded-full transition-all',
                          isExhausted
                            ? 'bg-red-600 dark:bg-red-400'
                            : isHigh
                              ? 'bg-amber-600 dark:bg-amber-400'
                              : 'bg-primary',
                        )}
                        style={{ width: `${pct}%` }}
                      />
                    </div>
                  </div>
                </TableCell>
                <TableCell className="font-mono tabular-nums">{budget.left}</TableCell>
                <TableCell className="font-mono tabular-nums">
                  {budget.sourceLeft !== null ? budget.sourceLeft : '—'}
                </TableCell>
                <TableCell className="whitespace-nowrap font-mono tabular-nums">
                  {budget.renewsInMillis !== null && budget.renewsInMillis > 0
                    ? formatCountdownPrecise(renewsMs)
                    : '—'}
                </TableCell>
                <TableCell className="whitespace-nowrap">
                  {budget.heldForMillis !== null && budget.heldForMillis > 0 ? (
                    <StatusBadge tone="warning" label={`Held ${formatCountdownPrecise(heldMs)}`} />
                  ) : (
                    <span className="text-muted-foreground">None</span>
                  )}
                </TableCell>
              </TableRow>
            )
          })}
        </TableBody>
      </Table>
    </section>
  )
}
