import * as React from 'react'
import { Link, useNavigate } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import { ArrowRight, Check, Code2, RotateCcw } from 'lucide-react'
import {
  healthAliveQueryOptions,
  healthQueryOptions,
  healthReadyQueryOptions,
  integrityListQueryOptions,
  limitsQueryOptions,
  POLL_MS,
  tasksQueryOptions,
} from '@/api/queries'
import { DcApiError } from '@/api/types'
import { StatePanel } from '@/components/shared/StatePanel'
import { StatusBadge, type StatusTone } from '@/components/shared/StatusBadge'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { sessionStore } from '@/lib/session-store'
import {
  DEMO_STEPS,
  demoProgressStore,
  evaluateDemoSteps,
  loadAcmeSpecInEditor,
  type DemoStepEvaluation,
} from './demo-steps'

function evaluationToBadge(evaluation: DemoStepEvaluation): { tone: StatusTone; label: string } {
  if (evaluation.status === 'done') {
    return {
      tone: 'success',
      label: evaluation.source === 'auto' ? 'Done (detected)' : 'Done',
    }
  }
  if (evaluation.status === 'in-progress') {
    return { tone: 'info', label: 'In progress' }
  }
  return { tone: 'neutral', label: 'Pending' }
}

export function DemoPage() {
  const navigate = useNavigate()

  const editorDraft = React.useSyncExternalStore(
    (cb) => sessionStore.subscribe(cb),
    () => sessionStore.getEditorDraft(),
  )
  const manualDone = React.useSyncExternalStore(
    (cb) => demoProgressStore.subscribe(cb),
    () => demoProgressStore.getManualDone(),
  )

  const healthQuery = useQuery(healthQueryOptions(undefined, POLL_MS.healthActive))
  const aliveQuery = useQuery(healthAliveQueryOptions(POLL_MS.healthActive))
  const readyQuery = useQuery(healthReadyQueryOptions(POLL_MS.healthActive))
  const tasksQuery = useQuery(tasksQueryOptions(POLL_MS.healthActive))
  const limitsQuery = useQuery(limitsQueryOptions(POLL_MS.limitsIdle))
  const integrityQuery = useQuery(integrityListQueryOptions(POLL_MS.integrityIdle))

  const hasRecordedOrdersRun = sessionStore.getRecordedRun(null, 'AcmeOrders') !== null

  const evaluations = React.useMemo(
    () =>
      evaluateDemoSteps({
        health: healthQuery.data,
        alive: aliveQuery.data,
        ready: readyQuery.data,
        tasks: tasksQuery.data ?? [],
        limits: limitsQuery.data ?? [],
        integrityChecks: integrityQuery.data ?? [],
        editorDraft,
        hasRecordedOrdersRun,
        manualDone,
      }),
    [
      healthQuery.data,
      aliveQuery.data,
      readyQuery.data,
      tasksQuery.data,
      limitsQuery.data,
      integrityQuery.data,
      editorDraft,
      hasRecordedOrdersRun,
      manualDone,
    ],
  )

  const completedCount = DEMO_STEPS.filter((step) => evaluations[step.id].status === 'done').length
  const progressPercent = Math.round((completedCount / DEMO_STEPS.length) * 100)

  const handleLoadInEditor = (specId: string, plantMistake?: boolean) => {
    const loaded = loadAcmeSpecInEditor(specId, { plantMistake })
    if (loaded) {
      void navigate({ to: '/editor' })
    }
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0 space-y-1">
          <h1 className="text-2xl font-bold tracking-tight">Acme guided demo</h1>
          <p className="text-sm text-muted-foreground">
            Ten-step walkthrough of Data Collector against the bundled Acme stand-in. Progress updates
            automatically as tasks, host limits, and integrity checks run.
          </p>
        </div>
        {manualDone.size > 0 ? (
          <Button
            type="button"
            variant="outline"
            size="sm"
            onClick={() => demoProgressStore.reset()}
          >
            <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" />
            <span>Reset checkoffs</span>
          </Button>
        ) : null}
      </div>

      {healthQuery.isLoading && !healthQuery.data ? (
        <StatePanel
          variant="loading"
          title="Checking live server state"
          description="Reading health, tasks, host limits, and integrity checks from dc."
        />
      ) : null}

      {healthQuery.isError ? (
        <StatePanel
          variant="error"
          title="Server not reachable"
          description={
            healthQuery.error instanceof DcApiError
              ? healthQuery.error.message
              : 'Could not reach dc. Start the Acme stack and try again.'
          }
          action={
            <Button type="button" variant="outline" size="sm" onClick={() => void healthQuery.refetch()}>
              Retry
            </Button>
          }
        />
      ) : null}

      {/* Overall progress */}
      <Card>
        <CardHeader className="pb-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div>
              <CardTitle>Walkthrough progress</CardTitle>
              <CardDescription>
                {completedCount} of {DEMO_STEPS.length} steps complete ({progressPercent}%)
              </CardDescription>
            </div>
            <StatusBadge
              tone={completedCount === DEMO_STEPS.length ? 'success' : completedCount > 0 ? 'info' : 'neutral'}
              label={
                completedCount === DEMO_STEPS.length
                  ? 'All steps complete'
                  : `${completedCount}/${DEMO_STEPS.length} complete`
              }
            />
          </div>
        </CardHeader>
        <CardContent>
          <div
            role="progressbar"
            aria-label="Acme demo progress"
            aria-valuemin={0}
            aria-valuemax={DEMO_STEPS.length}
            aria-valuenow={completedCount}
            className="h-2.5 w-full overflow-hidden rounded-full bg-muted"
          >
            <div
              className="h-full rounded-full bg-primary transition-all"
              style={{ width: `${progressPercent}%` }}
            />
          </div>
        </CardContent>
      </Card>

      {/* Ten-step checklist */}
      <ol className="space-y-4" aria-label="Acme demo steps">
        {DEMO_STEPS.map((step) => {
          const evaluation = evaluations[step.id]
          const badge = evaluationToBadge(evaluation)
          const isManual = manualDone.has(step.id)
          const isAutoDone = evaluation.status === 'done' && evaluation.source === 'auto'

          return (
            <li key={step.id}>
              <Card>
                <CardHeader className="pb-3">
                  <div className="flex flex-wrap items-start justify-between gap-3">
                    <div className="flex min-w-0 items-start gap-3">
                      <span
                        aria-hidden="true"
                        className="flex h-7 w-7 shrink-0 items-center justify-center rounded-full border border-border bg-muted text-xs font-bold text-foreground"
                      >
                        {step.number}
                      </span>
                      <div className="min-w-0 space-y-1">
                        <div className="flex flex-wrap items-center gap-2">
                          <CardTitle className="text-base">
                            Step {step.number}: {step.title}
                          </CardTitle>
                          <Badge variant="outline" className="font-mono text-[11px]">
                            {step.frRefs}
                          </Badge>
                        </div>
                        <CardDescription>{step.description}</CardDescription>
                      </div>
                    </div>
                    <StatusBadge tone={badge.tone} label={badge.label} />
                  </div>
                </CardHeader>
                <CardContent className="space-y-3">
                  <p className="text-xs text-muted-foreground">{evaluation.detail}</p>
                  <div className="flex flex-wrap items-center gap-2">
                    {step.specActions?.map((action) => (
                      <Button
                        key={`${step.id}-${action.specId}-${action.plantMistake ? 'mistake' : 'clean'}`}
                        type="button"
                        size="sm"
                        onClick={() => handleLoadInEditor(action.specId, action.plantMistake)}
                      >
                        <Code2 className="h-3.5 w-3.5" aria-hidden="true" />
                        <span>{action.label}</span>
                      </Button>
                    ))}
                    {step.links.map((link) => (
                      <Button key={`${step.id}-${link.to}`} asChild variant="outline" size="sm">
                        <Link to={link.to}>
                          <span>{link.label}</span>
                          <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
                        </Link>
                      </Button>
                    ))}
                    {!isAutoDone ? (
                      <Button
                        type="button"
                        variant={isManual ? 'secondary' : 'ghost'}
                        size="sm"
                        aria-pressed={isManual}
                        onClick={() => demoProgressStore.toggle(step.id)}
                      >
                        <Check className="h-3.5 w-3.5" aria-hidden="true" />
                        <span>{isManual ? 'Unmark done' : 'Mark done'}</span>
                      </Button>
                    ) : null}
                  </div>
                </CardContent>
              </Card>
            </li>
          )
        })}
      </ol>
    </div>
  )
}
