import { Fragment, useState } from 'react'
import { Link } from '@tanstack/react-router'
import { ChevronDown, ChevronRight } from 'lucide-react'
import type { WorkerResource } from '@/api/types'
import { CodeBlock } from '@/components/shared/CodeBlock'
import { StatePanel } from '@/components/shared/StatePanel'
import { StatusBadge } from '@/components/shared/StatusBadge'
import { Button } from '@/components/ui/button'
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from '@/components/ui/collapsible'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { formatTimestamp } from '@/lib/duration'
import { RunAgainButton } from './RunAgainButton'
import { computeTaskDuration, formatThreadDump, getTaskStatusTone } from './task-helpers'

export interface HistoryTableProps {
  history: WorkerResource[]
  nowMs?: number
}

function getRowKey(worker: WorkerResource, index: number): string {
  return worker['worker-id'] || `${worker.specificationId}-${worker.started ?? 'unknown'}-${index}`
}

function FailedRowDetails({ worker }: { worker: WorkerResource }) {
  const [threadDumpOpen, setThreadDumpOpen] = useState(false)
  const failureCause = worker['failure-cause']?.trim() || null
  const threadDump = formatThreadDump(worker['thread-dump'])

  return (
    <div className="space-y-3 py-1">
      {failureCause ? (
        <CodeBlock label="Failure cause" text={failureCause} maxHeightClass="max-h-64" />
      ) : (
        <p className="text-xs text-muted-foreground">No failure cause was reported by the server.</p>
      )}

      {threadDump ? (
        <Collapsible open={threadDumpOpen} onOpenChange={setThreadDumpOpen}>
          <CollapsibleTrigger asChild>
            <Button
              type="button"
              variant="outline"
              size="sm"
              aria-expanded={threadDumpOpen}
              className="gap-1.5"
            >
              {threadDumpOpen ? (
                <ChevronDown className="h-3.5 w-3.5" aria-hidden="true" />
              ) : (
                <ChevronRight className="h-3.5 w-3.5" aria-hidden="true" />
              )}
              <span>{threadDumpOpen ? 'Hide thread dump' : 'Show thread dump'}</span>
            </Button>
          </CollapsibleTrigger>
          <CollapsibleContent className="pt-2">
            <CodeBlock label="Thread dump" text={threadDump} maxHeightClass="max-h-96" />
          </CollapsibleContent>
        </Collapsible>
      ) : null}
    </div>
  )
}

export function HistoryTable({ history, nowMs }: HistoryTableProps) {
  const [expandedKeys, setExpandedKeys] = useState<Record<string, boolean>>({})
  const [fallbackNowMs] = useState(() => Date.now())
  const effectiveNowMs = nowMs ?? fallbackNowMs
  const visibleRows = history.slice(0, 25)

  const toggleExpanded = (key: string) => {
    setExpandedKeys((prev) => ({ ...prev, [key]: !prev[key] }))
  }

  if (visibleRows.length === 0) {
    return (
      <StatePanel
        variant="empty"
        title="No ended tasks yet"
        description="The server retains history only until it restarts."
      />
    )
  }

  return (
    <div className="space-y-2">
      <p className="text-xs text-muted-foreground">
        Showing {visibleRows.length} newest-first ended task{visibleRows.length === 1 ? '' : 's'} (max 25). The server
        keeps history only until it restarts.
      </p>
      <Table>
        <TableHeader>
          <TableRow>
            <TableHead>Status</TableHead>
            <TableHead>Specification</TableHead>
            <TableHead>Started</TableHead>
            <TableHead>Ended</TableHead>
            <TableHead>Duration</TableHead>
            <TableHead className="text-right">Actions</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {visibleRows.map((worker, index) => {
            const key = getRowKey(worker, index)
            const taskId = worker['worker-id']
            const isFailed = worker.status === 'FAILED'
            const isExpanded = Boolean(expandedKeys[key])
            const duration = computeTaskDuration(worker, effectiveNowMs, false)

            return (
              <Fragment key={key}>
                <TableRow
                  className={isFailed ? 'cursor-pointer' : undefined}
                  onClick={
                    isFailed
                      ? (event) => {
                          const el = event.target as HTMLElement | null
                          if (el?.closest('a, button')) return
                          toggleExpanded(key)
                        }
                      : undefined
                  }
                >
                  <TableCell className="whitespace-nowrap">
                    <div className="flex items-center gap-1.5">
                      {isFailed ? (
                        <Button
                          type="button"
                          variant="ghost"
                          size="icon"
                          className="h-7 w-7"
                          aria-expanded={isExpanded}
                          aria-label={
                            isExpanded
                              ? `Collapse failure details for ${worker.specificationId}`
                              : `Expand failure details for ${worker.specificationId}`
                          }
                          onClick={() => toggleExpanded(key)}
                        >
                          {isExpanded ? (
                            <ChevronDown className="h-4 w-4" aria-hidden="true" />
                          ) : (
                            <ChevronRight className="h-4 w-4" aria-hidden="true" />
                          )}
                        </Button>
                      ) : null}
                      <StatusBadge tone={getTaskStatusTone(worker.status)} label={worker.status || 'UNKNOWN'} />
                    </div>
                  </TableCell>
                  <TableCell>
                    <div className="min-w-[10rem] space-y-0.5">
                      {taskId ? (
                        <Link
                          to="/tasks/$taskId"
                          params={{ taskId }}
                          className="font-medium text-primary underline-offset-4 hover:underline"
                        >
                          {worker.specificationId || 'Unnamed specification'}
                        </Link>
                      ) : (
                        <span className="font-medium">{worker.specificationId || 'Unnamed specification'}</span>
                      )}
                      {worker.name && worker.name !== worker.specificationId ? (
                        <div className="text-xs text-muted-foreground">{worker.name}</div>
                      ) : null}
                      {taskId ? (
                        <div className="font-mono text-xs text-muted-foreground">{taskId}</div>
                      ) : null}
                    </div>
                  </TableCell>
                  <TableCell className="whitespace-nowrap font-mono text-xs" title={worker.started ?? undefined}>
                    {formatTimestamp(worker.started)}
                  </TableCell>
                  <TableCell className="whitespace-nowrap font-mono text-xs" title={worker.ended ?? undefined}>
                    {formatTimestamp(worker.ended)}
                  </TableCell>
                  <TableCell className="whitespace-nowrap font-mono text-xs">{duration}</TableCell>
                  <TableCell className="text-right">
                    <div className="inline-flex flex-col items-end gap-1">
                      <RunAgainButton
                        taskId={taskId}
                        specificationId={worker.specificationId}
                        name={worker.name}
                        compactNotice
                      />
                    </div>
                  </TableCell>
                </TableRow>
                {isFailed && isExpanded ? (
                  <TableRow className="bg-muted/30 hover:bg-muted/30">
                    <TableCell colSpan={6}>
                      <FailedRowDetails worker={worker} />
                    </TableCell>
                  </TableRow>
                ) : null}
              </Fragment>
            )
          })}
        </TableBody>
      </Table>
    </div>
  )
}
