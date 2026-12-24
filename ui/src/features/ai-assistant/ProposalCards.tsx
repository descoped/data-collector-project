import * as React from 'react'
import { useNavigate } from '@tanstack/react-router'
import {
  AlertCircle,
  AlertTriangle,
  ArrowRight,
  Check,
  CheckCircle2,
  Copy,
  FlaskConical,
  GitCompareArrows,
  KeyRound,
  Play,
  Radio,
  Undo2,
} from 'lucide-react'
import type {
  AiDryRunFixtureProposal,
  AiProposal,
  AiSpecEditProposal,
  AiTriedFunction,
  AiUiActionProposal,
} from '@/api/ai-client'
import { StatusBadge } from '@/components/shared/StatusBadge'
import { Button } from '@/components/ui/button'
import { sessionStore } from '@/lib/session-store'
import { aiStore } from './ai-store'
import { SpecDiffDialog } from './SpecDiffDialog'
import { uiWorkbenchBridge } from './ui-workbench-bridge'
import { fetchSample } from '@/features/author/fetch-sample'
import { useOutlineOf } from '@/lib/outline'

/** What a dry run made of the proposed text, so the operator sees which functions were tried and which were not. */
function TriedFunctions({ tried }: { tried: readonly AiTriedFunction[] }) {
  if (tried.length === 0) {
    return (
      <p className="flex items-center gap-1.5 text-xs text-muted-foreground">
        <AlertCircle className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
        <span>Not tried on a response. Dry run it before you start a task.</span>
      </p>
    )
  }
  return (
    <ul className="space-y-1 text-xs" aria-label="Dry run of this text">
      {tried.map((fn) => {
        const read = fn.problem === null && fn.items !== null && fn.items > 0
        const Icon = read ? CheckCircle2 : AlertTriangle
        return (
          <li key={fn.functionName} className="flex items-start gap-1.5">
            <Icon
              className={`mt-px h-3.5 w-3.5 shrink-0 ${read ? 'text-emerald-700 dark:text-emerald-400' : 'text-amber-700 dark:text-amber-400'}`}
              aria-hidden="true"
            />
            <span className="min-w-0 break-words">
              <code className="font-mono text-[11px]">{fn.functionName}</code>{' '}
              {fn.items === null
                ? `not tried: ${fn.problem}`
                : fn.problem !== null
                  ? `failed in the dry run: ${fn.problem}`
                  : `gave ${fn.items} ${fn.items === 1 ? 'entry' : 'entries'} in the dry run, ${fn.next === null ? 'no next page' : `next page ${fn.next}`}`}
            </span>
          </li>
        )
      })}
    </ul>
  )
}

function SpecEditCard({ proposal }: { proposal: AiSpecEditProposal }) {
  const navigate = useNavigate()
  const [diffOpen, setDiffOpen] = React.useState(false)
  const [applied, setApplied] = React.useState(Boolean(proposal.payload.applied))
  const [undone, setUndone] = React.useState(false)
  const [copiedKey, setCopiedKey] = React.useState<string | null>(null)
  const { payload } = proposal

  const handleApply = () => {
    const applyFn = aiStore.getApplyEditHandler()
    if (applyFn) {
      applyFn(payload.specification)
    } else {
      sessionStore.setEditorDraft({ text: payload.specification, label: payload.title })
      void navigate({ to: '/author' })
    }
    setUndone(false)
    setApplied(true)
    if (!payload.applied) {
      window.setTimeout(() => setApplied(false), 2500)
    }
  }

  const handleUndo = () => {
    if (payload.previousSpecification === undefined) return
    const applyFn = aiStore.getApplyEditHandler()
    if (applyFn) {
      applyFn(payload.previousSpecification)
    } else {
      sessionStore.setEditorDraft({ text: payload.previousSpecification })
      void navigate({ to: '/author' })
    }
    setApplied(false)
    setUndone(true)
  }

  const handleCopyProperty = (line: string, key: string) => {
    void navigator.clipboard?.writeText(line)
    setCopiedKey(key)
    window.setTimeout(() => setCopiedKey(null), 1800)
  }

  return (
    <div className="space-y-3 rounded-lg border border-border bg-card p-3 shadow-xs">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div className="min-w-0 space-y-0.5">
          <div className="text-sm font-semibold text-foreground">{payload.title}</div>
          {payload.summary ? <p className="text-xs text-muted-foreground">{payload.summary}</p> : null}
        </div>
        {payload.valid && payload.warningCount === 0 ? (
          <StatusBadge tone="success" label="Valid · 0 errors" />
        ) : payload.valid ? (
          <StatusBadge tone="warning" label={`Valid · ${payload.warningCount} warning${payload.warningCount === 1 ? '' : 's'}`} />
        ) : (
          <StatusBadge tone="danger" label={`${payload.errorCount} error${payload.errorCount === 1 ? '' : 's'}`} />
        )}
      </div>

      {payload.operatorRequirements.length > 0 ? (
        <div className="space-y-1.5 rounded-md border border-border/80 bg-muted/40 p-2.5">
          <div className="flex items-center gap-1.5 text-xs font-medium text-foreground">
            <KeyRound className="h-3.5 w-3.5 text-primary shrink-0" aria-hidden="true" />
            <span>Operator configuration checklist</span>
          </div>
          <ul className="space-y-1">
            {payload.operatorRequirements.map((req) => {
              const propLine = `${req.propertyKey}=${req.suggestedValue}`
              return (
                <li
                  key={req.propertyKey}
                  className="flex flex-wrap items-center justify-between gap-1.5 text-xs"
                >
                  <div className="flex min-w-0 items-center gap-1.5">
                    {req.configured === true ? (
                      <CheckCircle2
                        className="h-3.5 w-3.5 shrink-0 text-emerald-700 dark:text-emerald-400"
                        aria-label="Configured on server"
                      />
                    ) : req.configured === false ? (
                      <AlertTriangle
                        className="h-3.5 w-3.5 shrink-0 text-amber-700 dark:text-amber-400"
                        aria-label="Not configured on server"
                      />
                    ) : (
                      <AlertCircle
                        className="h-3.5 w-3.5 shrink-0 text-muted-foreground"
                        aria-label="Configuration unknown"
                      />
                    )}
                    <code className="truncate font-mono text-[11px] text-foreground" title={propLine}>
                      {propLine}
                    </code>
                  </div>
                  <Button
                    type="button"
                    variant="ghost"
                    size="sm"
                    className="h-6 px-1.5 text-[11px]"
                    onClick={() => handleCopyProperty(propLine, req.propertyKey)}
                    aria-label={`Copy ${req.propertyKey}`}
                  >
                    {copiedKey === req.propertyKey ? (
                      <Check className="h-3 w-3" aria-hidden="true" />
                    ) : (
                      <Copy className="h-3 w-3" aria-hidden="true" />
                    )}
                    <span>{copiedKey === req.propertyKey ? 'Copied' : 'Copy'}</span>
                  </Button>
                </li>
              )
            })}
          </ul>
        </div>
      ) : null}

      {payload.valid ? <TriedFunctions tried={payload.tried} /> : null}

      {payload.notes.length > 0 ? (
        <ul className="list-disc space-y-0.5 pl-4 text-xs text-muted-foreground">
          {payload.notes.map((note, idx) => (
            <li key={idx}>{note}</li>
          ))}
        </ul>
      ) : null}

      <div className="flex flex-wrap items-center gap-2 pt-0.5">
        <Button type="button" variant="outline" size="sm" onClick={() => setDiffOpen(true)}>
          <GitCompareArrows className="h-3.5 w-3.5" aria-hidden="true" />
          <span>{payload.applied ? 'View diff' : 'Preview diff'}</span>
        </Button>
        {payload.applied && !undone && payload.previousSpecification !== undefined ? (
          <Button type="button" variant="outline" size="sm" onClick={handleUndo}>
            <Undo2 className="h-3.5 w-3.5" aria-hidden="true" />
            <span>Undo edit</span>
          </Button>
        ) : (
          <Button type="button" size="sm" onClick={handleApply}>
            <Check className="h-3.5 w-3.5" aria-hidden="true" />
            <span>{applied ? 'Applied' : undone ? 'Re-apply to editor' : 'Apply to editor'}</span>
          </Button>
        )}
      </div>

      <SpecDiffDialog
        open={diffOpen}
        onOpenChange={setDiffOpen}
        title={payload.title}
        original={payload.previousSpecification ?? sessionStore.getEditorDraft().text}
        modified={payload.specification}
        onApply={handleApply}
      />
    </div>
  )
}

function DryRunFixtureCard({ proposal }: { proposal: AiDryRunFixtureProposal }) {
  const navigate = useNavigate()
  const [loaded, setLoaded] = React.useState(false)
  const { payload } = proposal

  const handleLoad = () => {
    const current = sessionStore.getEditorDraft()
    const nextAnswer = {
      id: `ai-fixture-${Date.now()}`,
      label: `AI fixture (${payload.functionName}, HTTP ${payload.status})`,
      path: payload.functionName,
      status: payload.status,
      contentType: payload.headers['content-type'] ?? payload.headers['Content-Type'] ?? 'application/json',
      body: payload.body,
    }
    sessionStore.setEditorDraft({
      defaultFunction: payload.functionName,
      defaultArguments: payload.arguments,
      savedAnswers: [nextAnswer, ...current.savedAnswers],
    })
    void navigate({ to: '/author' })
    setLoaded(true)
    window.setTimeout(() => setLoaded(false), 2500)
  }

  return (
    <div className="space-y-2 rounded-lg border border-border bg-card p-3">
      <div className="flex items-center justify-between gap-2">
        <div className="flex items-center gap-1.5 text-sm font-semibold text-foreground">
          <FlaskConical className="h-4 w-4 text-primary shrink-0" aria-hidden="true" />
          <span>Dry-run fixture: {payload.functionName}</span>
        </div>
        <span className="font-mono text-xs text-muted-foreground">HTTP {payload.status}</span>
      </div>
      <p className="text-xs text-muted-foreground">{payload.summary}</p>
      <Button type="button" variant="outline" size="sm" onClick={handleLoad}>
        <span>{loaded ? 'Loaded in Dry Run' : 'Load into Dry Run'}</span>
        <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
      </Button>
    </div>
  )
}

function ActionProposalCard({ proposal }: { proposal: AiUiActionProposal }) {
  const navigate = useNavigate()
  const [starting, setStarting] = React.useState(false)
  const [started, setStarted] = React.useState(false)
  const [outcome, setOutcome] = React.useState<string | null>(null)
  const { payload } = proposal

  const handleAction = async () => {
    switch (payload.action) {
      case 'confirm_start_task': {
        setStarting(true)
        try {
          const ok = await uiWorkbenchBridge.submitStartTask()
          if (ok) setStarted(true)
        } finally {
          setStarting(false)
        }
        break
      }
      case 'confirm_fetch_sample': {
        // the operator's click is what sends the one request to the source
        setStarting(true)
        setOutcome(null)
        try {
          const fetched = await fetchSample(payload.target, payload.arguments)
          if ('problem' in fetched) {
            setOutcome(fetched.problem)
          } else {
            setStarted(true)
            setOutcome(`Fetched: ${fetched.label}. It is now the newest sample in the workbench.`)
          }
        } finally {
          setStarting(false)
        }
        break
      }
      case 'start_test_run': {
        const current = sessionStore.getEditorDraft()
        sessionStore.setEditorDraft({
          settings: {
            ...current.settings,
            limit: payload.limit ?? 10,
          },
        })
        void navigate({ to: '/author' })
        break
      }
      case 'open_limits':
        void navigate({ to: '/hosts' })
        break
      case 'open_draft':
        void navigate({ to: '/author/draft' })
        break
    }
  }

  const isConfirmStart = payload.action === 'confirm_start_task'
  const isFetch = payload.action === 'confirm_fetch_sample'
  const sends = isConfirmStart || isFetch
  // the kind of the function a fetch would send, from the text in the editor when the card is drawn; the operator
  // cannot send it before the card can say whether it writes
  const outline = useOutlineOf(isFetch ? sessionStore.getEditorDraft().text : '')
  const fetchKind = outline?.functions.find((fn) => fn.id === payload.target)?.kind
  const fetchWrites = fetchKind === 'post' || fetchKind === 'put' || fetchKind === 'delete'

  return (
    <div className="space-y-2 rounded-lg border border-border bg-card p-3">
      <p className="text-xs text-muted-foreground">{payload.reason}</p>
      {isFetch ? (
        <p className="text-xs text-muted-foreground">
          Sends the {fetchWrites ? `${fetchKind} ` : ''}request of <span className="font-mono">{payload.target}</span> to
          its source, once. Nothing is stored.
          {fetchWrites ? ` A ${fetchKind} may change something at the source.` : ''} The assistant can then read the
          response, and what it reads is sent to the model vendor.
        </p>
      ) : null}
      <Button
        type="button"
        variant={sends ? 'default' : 'outline'}
        size="sm"
        disabled={starting || started || outline === null}
        onClick={() => void handleAction()}
      >
        {isConfirmStart ? <Play className="h-3.5 w-3.5" aria-hidden="true" /> : null}
        {isFetch ? <Radio className="h-3.5 w-3.5" aria-hidden="true" /> : null}
        <span>
          {isFetch
            ? started
              ? 'Fetched'
              : starting
                ? 'Fetching...'
                : payload.label
            : started
              ? 'Task submitted'
              : starting
                ? 'Starting...'
                : payload.label}
        </span>
        {!sends ? <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" /> : null}
      </Button>
      {outcome ? (
        <p role="status" className="text-xs text-muted-foreground">
          {outcome}
        </p>
      ) : null}
    </div>
  )
}

export function ProposalCards({ proposals }: { proposals: readonly AiProposal[] }) {
  if (proposals.length === 0) return null
  return (
    <div className="space-y-2 pt-1">
      {proposals.map((proposal, idx) => {
        switch (proposal.kind) {
          case 'spec_edit':
            return <SpecEditCard key={idx} proposal={proposal} />
          case 'dry_run_fixture':
            return <DryRunFixtureCard key={idx} proposal={proposal} />
          case 'action':
            return <ActionProposalCard key={idx} proposal={proposal} />
        }
      })}
    </div>
  )
}
