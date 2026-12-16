import { Link } from '@tanstack/react-router'
import { AlertCircle, AlertTriangle, CheckCircle2, ExternalLink, MapPin, Sparkles } from 'lucide-react'
import type { Diagnostic } from '@/api/types'
import { Button } from '@/components/ui/button'
import { StatusBadge } from '@/components/shared/StatusBadge'
import { StatePanel } from '@/components/shared/StatePanel'
import { isQueryDiagnostic } from './uses-helper'

export type ValidationViewState =
  | { status: 'idle' }
  | { status: 'checking' }
  | { status: 'valid'; diagnostics: Diagnostic[] }
  | { status: 'valid-with-warnings'; diagnostics: Diagnostic[] }
  | { status: 'invalid'; diagnostics: Diagnostic[] }
  | { status: 'error'; message: string }

export interface DiagnosticsPanelProps {
  state: ValidationViewState
  onJump: (line: number, column: number) => void
  panelRef?: React.RefObject<HTMLDivElement | null>
  onFixWithAi?: () => void
}

export function DiagnosticsPanel({ state, onJump, panelRef, onFixWithAi }: DiagnosticsPanelProps) {
  const diagnostics =
    state.status === 'valid' || state.status === 'valid-with-warnings' || state.status === 'invalid'
      ? state.diagnostics
      : []

  const hasQueryDiagnostics = diagnostics.some(isQueryDiagnostic)

  return (
    <div
      ref={panelRef}
      tabIndex={-1}
      aria-label="Problems"
      className="space-y-3 rounded-lg border border-border bg-card p-4 focus-visible:outline-2 focus-visible:outline-ring"
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="text-sm font-semibold">Check result</h2>
        <div className="flex flex-wrap items-center gap-2">
          {onFixWithAi && state.status === 'invalid' ? (
            <Button type="button" variant="outline" size="sm" className="h-7 px-2 text-xs" onClick={onFixWithAi}>
              <Sparkles className="h-3.5 w-3.5 text-primary" aria-hidden="true" />
              <span>Fix with AI</span>
            </Button>
          ) : null}
          {state.status === 'checking' ? (
            <StatusBadge tone="running" label="Checking" />
          ) : state.status === 'valid' ? (
            <StatusBadge tone="success" label="Valid" />
          ) : state.status === 'valid-with-warnings' ? (
            <StatusBadge tone="warning" label="Valid, with warnings" />
          ) : state.status === 'invalid' ? (
            <StatusBadge tone="danger" label="Invalid" />
          ) : state.status === 'error' ? (
            <StatusBadge tone="danger" label="Check failed" />
          ) : (
            <StatusBadge tone="neutral" label="Not checked yet" />
          )}
        </div>
      </div>

      {state.status === 'error' ? (
        <StatePanel variant="error" title="Could not check specification" description={state.message} />
      ) : state.status === 'idle' ? (
        <p className="text-sm text-muted-foreground">
          Paste a specification or pick one from the Acme gallery. Validation runs after 1 second without typing, or press Check.
        </p>
      ) : state.status === 'valid' && diagnostics.length === 0 ? (
        <div role="status" className="flex items-center gap-2 text-sm text-emerald-900 dark:text-emerald-200">
          <CheckCircle2 className="h-4 w-4 shrink-0" aria-hidden="true" />
          <span>No problems found.</span>
        </div>
      ) : diagnostics.length > 0 ? (
        <div className="space-y-2">
          {hasQueryDiagnostics ? (
            <p
              role="note"
              className="rounded-md border border-amber-700/30 bg-amber-50 px-3 py-2 text-xs text-amber-950 dark:border-amber-400/30 dark:bg-amber-950/40 dark:text-amber-100"
            >
              A query error&apos;s place is approximate; check the query on the marked line.
            </p>
          ) : null}

          <ul className="divide-y divide-border rounded-md border border-border" aria-label="Diagnostic list">
            {diagnostics.map((diag, index) => {
              const isError = diag.severity === 'ERROR'
              const line = diag.line ?? 1
              const col = diag.column ?? 1
              const approx = isQueryDiagnostic(diag)
              return (
                <li
                  key={`${diag.code}-${line}-${col}-${index}`}
                  className="flex flex-col gap-1.5 p-3 text-sm"
                >
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div className="flex min-w-0 flex-wrap items-center gap-2">
                      {isError ? (
                        <span className="inline-flex items-center gap-1 text-xs font-semibold text-red-800 dark:text-red-300">
                          <AlertCircle className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                          ERROR
                        </span>
                      ) : (
                        <span className="inline-flex items-center gap-1 text-xs font-semibold text-amber-900 dark:text-amber-300">
                          <AlertTriangle className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                          WARNING
                        </span>
                      )}

                      <Link
                        to="/language"
                        search={{ code: diag.code }}
                        className="inline-flex items-center gap-1 rounded bg-muted px-1.5 py-0.5 font-mono text-xs font-medium text-primary underline-offset-2 hover:underline"
                        title={`Open ${diag.code} in Language reference`}
                      >
                        <span>{diag.code}</span>
                        <ExternalLink className="h-3 w-3 shrink-0" aria-hidden="true" />
                      </Link>

                      {diag.address ? (
                        <span className="truncate font-mono text-xs text-muted-foreground">{diag.address}</span>
                      ) : null}

                      {approx ? (
                        <span className="text-xs text-amber-900 dark:text-amber-300">(approximate place)</span>
                      ) : null}
                    </div>

                    <button
                      type="button"
                      onClick={() => onJump(line, col)}
                      className="inline-flex shrink-0 items-center gap-1 rounded-md border border-border bg-background px-2 py-0.5 font-mono text-xs text-foreground hover:bg-muted focus-visible:outline-2 focus-visible:outline-ring cursor-pointer"
                    >
                      <MapPin className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                      <span>
                        Line {line}
                        {diag.column !== null ? `, col ${col}` : ''}
                      </span>
                    </button>
                  </div>

                  <button
                    type="button"
                    onClick={() => onJump(line, col)}
                    className="w-full cursor-pointer break-words rounded text-left text-sm text-foreground hover:underline focus-visible:outline-2 focus-visible:outline-ring"
                  >
                    {diag.message}
                  </button>
                </li>
              )
            })}
          </ul>
        </div>
      ) : null}
    </div>
  )
}
