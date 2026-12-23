import { AlertCircle, AlertTriangle, ArrowUpRight, Globe, Shield, Sparkles } from 'lucide-react'
import type { Diagnostic, DryRunResult, DryRunSentRequest } from '@/api/types'
import { CodeBlock } from '@/components/shared/CodeBlock'
import { StatusBadge } from '@/components/shared/StatusBadge'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { aiStore, useAiAvailability } from '@/features/ai-assistant'

export interface DryRunResultViewProps {
  result: DryRunResult
}

function getOriginDisplay(urlOrOrigin: string): string {
  try {
    return new URL(urlOrOrigin).origin
  } catch {
    return urlOrOrigin
  }
}

function RequestSummary({ request, title }: { request: DryRunSentRequest; title: string }) {
  const headerEntries = Object.entries(request.headers ?? {})
  const defaultHeaderEntries = Object.entries(request.defaultHeaders ?? {})

  return (
    <section className="space-y-2 rounded-md border border-border bg-background p-3">
      <h4 className="text-xs font-semibold uppercase tracking-wide text-muted-foreground">{title}</h4>
      <div className="flex flex-wrap items-center gap-2 font-mono text-xs">
        <Badge variant="info">{request.method}</Badge>
        <span className="break-all text-foreground">{request.url}</span>
      </div>
      {request.auth ? (
        <p className="text-xs text-muted-foreground">
          Auth login: <span className="font-mono font-medium text-foreground">{request.auth}</span>
        </p>
      ) : null}
      {headerEntries.length > 0 ? (
        <div className="space-y-1">
          <p className="text-xs font-medium text-muted-foreground">Headers</p>
          <ul className="space-y-0.5 font-mono text-xs">
            {headerEntries.map(([name, values]) => (
              <li key={name} className="break-all">
                <span className="font-semibold">{name}:</span> {values.join(', ')}
              </li>
            ))}
          </ul>
        </div>
      ) : null}
      {defaultHeaderEntries.length > 0 ? (
        <div className="space-y-1">
          <p className="text-xs font-medium text-muted-foreground">Default headers added by dc</p>
          <ul className="space-y-0.5 font-mono text-xs">
            {defaultHeaderEntries.map(([name, value]) => (
              <li key={name} className="break-all">
                <span className="font-semibold">{name}:</span> {value}
              </li>
            ))}
          </ul>
        </div>
      ) : null}
    </section>
  )
}

export function DryRunDiagnosticsList({ diagnostics }: { diagnostics: Diagnostic[] }) {
  if (diagnostics.length === 0) return null
  return (
    <section className="space-y-2 rounded-md border border-border bg-background p-3">
      <h4 className="text-xs font-semibold uppercase tracking-wide text-muted-foreground">
        Diagnostics ({diagnostics.length})
      </h4>
      <ul className="space-y-1.5">
        {diagnostics.map((diag, idx) => (
          <li
            key={`${diag.code}-${diag.line ?? 0}-${idx}`}
            className="flex flex-col gap-1 rounded border border-border p-2 text-xs"
          >
            <div className="flex flex-wrap items-center gap-2">
              {diag.severity === 'ERROR' ? (
                <span className="inline-flex items-center gap-1 font-semibold text-red-800 dark:text-red-300">
                  <AlertCircle className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                  ERROR
                </span>
              ) : (
                <span className="inline-flex items-center gap-1 font-semibold text-amber-900 dark:text-amber-300">
                  <AlertTriangle className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                  WARNING
                </span>
              )}
              <span className="rounded bg-muted px-1.5 py-0.5 font-mono">{diag.code}</span>
              {diag.line !== null ? (
                <span className="font-mono text-muted-foreground">
                  line {diag.line}
                  {diag.column !== null ? `:${diag.column}` : ''}
                </span>
              ) : null}
            </div>
            <p className="break-words text-foreground">{diag.message}</p>
          </li>
        ))}
      </ul>
    </section>
  )
}

export function DryRunResultView({ result }: DryRunResultViewProps) {
  const { available: aiAvailable } = useAiAvailability()
  const redirectOrigin = result.redirect ? getOriginDisplay(result.redirect) : null
  const itemCount = result.items?.length ?? 0
  const showFixWithAi = aiAvailable && (Boolean(result.failure) || itemCount === 0)

  return (
    <div className="space-y-3" aria-label="Dry run result">
      {/* Header summary */}
      <div className="flex flex-wrap items-center gap-2 rounded-md border border-border bg-background p-3 text-xs">
        <span className="font-medium text-muted-foreground">Function:</span>
        <span className="font-mono font-semibold text-foreground">{result.function}</span>

        {result.next !== null && result.next !== undefined ? (
          <Badge variant="info" className="font-mono">
            next: {String(result.next)}
          </Badge>
        ) : null}

        {result.endOfStream ? <StatusBadge tone="neutral" label="End of stream" /> : null}
        {result.ends === true ? <StatusBadge tone="neutral" label="Feed ends" /> : null}
        {result.ends === false ? <StatusBadge tone="info" label="More pages" /> : null}
        {result.keptPage ? (
          <Badge variant="secondary" className="font-mono">
            keptPage: {result.keptPage}
          </Badge>
        ) : null}

        {showFixWithAi ? (
          <Button
            type="button"
            variant="outline"
            size="sm"
            className="ml-auto h-6 px-2 text-xs"
            onClick={() =>
              aiStore.openWithPrompt({
                prompt: `My dry run of function '${result.function}' produced ${itemCount} items${result.failure ? ` and failed with: ${result.failure}` : ''}. Inspect my specification and dry-run result, fix the queries or paging, verify with dry_run_spec, and propose the diff.`,
                contextOverride: {
                  dryRun: {
                    functionName: result.function,
                    lastResultSummary: JSON.stringify({
                      items: itemCount,
                      next: result.next,
                      ends: result.ends,
                      failure: result.failure,
                    }),
                  },
                },
              })
            }
          >
            <Sparkles className="h-3 w-3 text-primary" aria-hidden="true" />
            <span>Fix queries with AI</span>
          </Button>
        ) : null}
      </div>

      {/* Redirect target origin (FR-12: not a refusal) */}
      {result.redirect ? (
        <div
          role="status"
          className="flex items-start gap-2 rounded-md border border-sky-700/40 bg-sky-50 p-3 text-xs text-sky-950 dark:border-sky-400/40 dark:bg-sky-950/40 dark:text-sky-100"
        >
          <ArrowUpRight className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <div className="min-w-0 space-y-0.5">
            <p className="font-semibold">
              Redirect leads to origin <span className="font-mono">{redirectOrigin}</span>
            </p>
            <p className="break-all font-mono">{result.redirect}</p>
          </div>
        </div>
      ) : null}

      {/* Failure */}
      {result.failure ? (
        <div
          role="alert"
          className="space-y-1.5 rounded-md border border-red-700/40 bg-red-50 p-3 text-xs text-red-950 dark:border-red-400/40 dark:bg-red-950/40 dark:text-red-100"
        >
          <div className="flex items-center gap-1.5 font-semibold">
            <AlertCircle className="h-4 w-4 shrink-0" aria-hidden="true" />
            <span>Dry run failure</span>
          </div>
          <CodeBlock text={result.failure} maxHeightClass="max-h-40" />
        </div>
      ) : null}

      {/* Diagnostics */}
      <DryRunDiagnosticsList diagnostics={result.diagnostics ?? []} />

      {/* Outgoing Request */}
      {result.request ? <RequestSummary request={result.request} title="Outgoing request" /> : null}

      {/* What the page would publish: the same rail a topic's stream is drawn with. Text only, never markup. */}
      <section aria-label="What this page would store">
        <div className="mb-2 flex items-baseline justify-between gap-3">
          <h4 className="eyebrow">This page would publish</h4>
          <span className="num text-xs text-ink-faint">
            {result.items.length} {result.items.length === 1 ? 'position' : 'positions'}
          </span>
        </div>
        {result.items.length === 0 ? (
          <p className="text-sm text-ink-muted">Nothing: the query for the entries matched nothing in this response.</p>
        ) : (
          <ol className="stream-rail">
            {result.items.map((item, idx) => (
              <li key={`${item.position ?? 'item'}-${idx}`} className="relative">
                <span className="stream-dot" data-kind="would" aria-hidden="true" />
                <details className="group rounded-sm open:bg-surface open:ring-1 open:ring-line">
                  <summary className="flex cursor-pointer list-none items-baseline gap-3 rounded-sm px-2 py-1 hover:bg-sunken">
                    <span className="min-w-0 flex-1 truncate font-mono text-[0.8125rem] text-ink">
                      {item.position ?? '(no position)'}
                    </span>
                    <span className="shrink-0 font-mono text-xs text-ink-faint">
                      {item.stored.map((doc) => doc.key).join(' · ')}
                    </span>
                    {item.calls.length > 0 ? (
                      <span className="shrink-0 font-mono text-xs text-accent-foreground">
                        +{item.calls.length} {item.calls.length === 1 ? 'call' : 'calls'}
                      </span>
                    ) : null}
                  </summary>
                  <div className="space-y-2 px-2 pb-2 pt-1">
                    {item.stored.map((doc, docIdx) => (
                      <div key={`${doc.key}-${docIdx}`} className="space-y-1.5 text-xs">
                        <div className="flex flex-wrap items-center gap-2">
                          <span className="font-mono font-semibold">{doc.key}</span>
                          <Badge variant="secondary">{doc.resourceType}</Badge>
                          {doc.contentType ? (
                            <span className="font-mono text-muted-foreground">{doc.contentType}</span>
                          ) : null}
                          <span className="num text-muted-foreground">{doc.size} B</span>
                        </div>
                        <p className="break-all font-mono text-[11px] text-muted-foreground">sha256: {doc.sha256}</p>
                        {doc.state && Object.keys(doc.state).length > 0 ? (
                          <div className="flex flex-wrap gap-1.5">
                            {Object.entries(doc.state).map(([k, v]) => (
                              <Badge key={k} variant="outline" className="font-mono text-[11px]">
                                {k}={v === null ? 'null' : String(v)}
                              </Badge>
                            ))}
                          </div>
                        ) : null}
                        {doc.text !== null ? (
                          <CodeBlock label={`Stored text (${doc.key})`} text={doc.text} maxHeightClass="max-h-48" />
                        ) : null}
                      </div>
                    ))}
                    {item.calls.map((call, callIdx) => (
                      <div key={`${call.function}-${callIdx}`} className="text-xs">
                        <div className="font-mono font-semibold">
                          call {call.function}({Object.entries(call.arguments)
                            .map(([k, v]) => `${k}=${String(v)}`)
                            .join(', ')})
                        </div>
                        {call.request ? (
                          <p className="break-all font-mono text-[11px] text-muted-foreground">
                            {call.request.method} {call.request.url}
                          </p>
                        ) : null}
                      </div>
                    ))}
                  </div>
                </details>
              </li>
            ))}
          </ol>
        )}
        {result.items.length > 0 ? (
          <p className="mt-2 pl-6 text-xs text-ink-faint">
            {result.next !== null && result.next !== undefined
              ? `then the next page, ${String(result.next)}`
              : result.ends === true || result.endOfStream
                ? 'and the stream ends here'
                : null}
          </p>
        ) : null}
      </section>

      {/* Top-level reported calls */}
      {result.calls.length > 0 ? (
        <section className="space-y-2 rounded-md border border-border bg-background p-3">
          <h4 className="text-xs font-semibold uppercase tracking-wide text-muted-foreground">
            Calls ({result.calls.length})
          </h4>
          <ul className="space-y-2">
            {result.calls.map((call, idx) => (
              <li key={`${call.function}-${idx}`} className="space-y-1.5 rounded border border-border p-2 text-xs">
                <p className="font-mono font-semibold">
                  {call.function}({Object.entries(call.arguments)
                    .map(([k, v]) => `${k}=${String(v)}`)
                    .join(', ')})
                </p>
                {call.request ? (
                  <p className="break-all font-mono text-muted-foreground">
                    {call.request.method} {call.request.url}
                  </p>
                ) : null}
              </li>
            ))}
          </ul>
        </section>
      ) : null}

      {/* Crawl details */}
      {result.crawl ? (
        <section className="space-y-2 rounded-md border border-border bg-background p-3 text-xs">
          <div className="flex items-center gap-1.5 font-semibold uppercase tracking-wide text-muted-foreground">
            <Globe className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
            <h4>Crawl entry</h4>
          </div>
          <div className="grid grid-cols-1 gap-1 sm:grid-cols-2">
            <p className="break-all">
              <span className="text-muted-foreground">URL: </span>
              <span className="font-mono">{result.crawl.url}</span>
            </p>
            <p>
              <span className="text-muted-foreground">Outcome: </span>
              <Badge variant="secondary">{result.crawl.outcome}</Badge>
            </p>
            <p>
              <span className="text-muted-foreground">Depth: </span>
              <span className="font-mono">{result.crawl.depth}</span>
            </p>
            {result.crawl.status !== null ? (
              <p>
                <span className="text-muted-foreground">Status: </span>
                <span className="font-mono">{result.crawl.status}</span>
              </p>
            ) : null}
            {result.crawl.kind ? (
              <p>
                <span className="text-muted-foreground">Kind: </span>
                <span className="font-mono">{result.crawl.kind}</span>
              </p>
            ) : null}
            {result.crawl.robots ? (
              <p>
                <span className="text-muted-foreground">Robots: </span>
                <span className="font-mono">{result.crawl.robots}</span>
              </p>
            ) : null}
          </div>
          <div className="flex flex-wrap gap-1.5">
            {result.crawl.noindex ? <Badge variant="warning">noindex</Badge> : null}
            {result.crawl.nofollow ? <Badge variant="warning">nofollow</Badge> : null}
            {result.crawl.overridden ? <Badge variant="info">robots overridden</Badge> : null}
            {result.crawl.links !== null ? (
              <Badge variant="outline">{result.crawl.links} links found</Badge>
            ) : null}
          </div>
          {result.crawl.listed.length > 0 ? (
            <div className="overflow-x-auto rounded border border-border">
              <table className="w-full text-left text-xs">
                <thead className="border-b border-border bg-muted/50">
                  <tr>
                    <th className="px-2 py-1.5 font-medium">Link URL</th>
                    <th className="px-2 py-1.5 font-medium">Fate</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-border">
                  {result.crawl.listed.map((link, idx) => (
                    <tr key={`${link.url}-${idx}`}>
                      <td className="break-all px-2 py-1.5 font-mono">{link.url}</td>
                      <td className="px-2 py-1.5">
                        <Badge variant={link.fate === 'followed' ? 'success' : 'secondary'}>
                          {link.fate}
                        </Badge>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          ) : null}
        </section>
      ) : null}

      {/* Host limits preview */}
      {result.limits ? (
        <section className="space-y-2 rounded-md border border-border bg-background p-3 text-xs">
          <div className="flex items-center gap-1.5 font-semibold uppercase tracking-wide text-muted-foreground">
            <Shield className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
            <h4>Host limits preview</h4>
          </div>
          <dl className="grid grid-cols-2 gap-x-3 gap-y-1.5">
            <div>
              <dt className="text-muted-foreground">Host</dt>
              <dd className="break-all font-mono font-medium">{result.limits.host}</dd>
            </div>
            <div>
              <dt className="text-muted-foreground">Concurrency</dt>
              <dd className="font-mono">{result.limits.atOnce ?? 'default'}</dd>
            </div>
            <div>
              <dt className="text-muted-foreground">Spacing</dt>
              <dd className="font-mono">
                {result.limits.spacingMillis !== null ? `${result.limits.spacingMillis} ms` : 'none'}
              </dd>
            </div>
            <div>
              <dt className="text-muted-foreground">Start / Cost</dt>
              <dd className="font-mono">
                {result.limits.start ?? 'default'} / {result.limits.cost ?? 1}
              </dd>
            </div>
            {result.limits.busyWhen.length > 0 ? (
              <div>
                <dt className="text-muted-foreground">Busy statuses</dt>
                <dd className="font-mono">{result.limits.busyWhen.join(', ')}</dd>
              </div>
            ) : null}
            {result.limits.blockedWhen.length > 0 ? (
              <div>
                <dt className="text-muted-foreground">Blocked statuses</dt>
                <dd className="font-mono">{result.limits.blockedWhen.join(', ')}</dd>
              </div>
            ) : null}
          </dl>
        </section>
      ) : null}
    </div>
  )
}
