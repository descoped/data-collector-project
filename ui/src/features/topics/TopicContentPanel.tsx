import * as React from 'react'
import { Link } from '@tanstack/react-router'
import { ArrowRight, Code2, Lock, Search } from 'lucide-react'
import { isValidTopicName } from '@/api/server-workarounds'
import { DcApiError } from '@/api/types'
import { CodeBlock } from '@/components/shared/CodeBlock'
import { StatePanel } from '@/components/shared/StatePanel'
import { StatusBadge } from '@/components/shared/StatusBadge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import {
  httpTopicContentAdapter,
  type TopicContentAdapter,
  type TopicContentPage,
} from './topic-content-adapter'

export interface TopicContentPanelProps {
  initialTopic?: string
  adapter?: TopicContentAdapter
}

type ContentViewState =
  | { kind: 'idle' }
  | { kind: 'loading'; topic: string }
  | { kind: 'absent'; topic: string }
  | { kind: 'ready'; page: TopicContentPage }
  | { kind: 'error'; topic: string; message: string }

export function TopicContentPanel({
  initialTopic = '',
  adapter = httpTopicContentAdapter,
}: TopicContentPanelProps) {
  const [topicInput, setTopicInput] = React.useState(initialTopic)
  const [validationError, setValidationError] = React.useState<string | null>(null)
  const [viewState, setViewState] = React.useState<ContentViewState>({ kind: 'idle' })

  const handleBrowse = async (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    const trimmed = topicInput.trim()
    if (!isValidTopicName(trimmed)) {
      setValidationError(
        'Topic names start with a letter or digit and use only letters, digits, underscores, dots, or hyphens (up to 200 characters).',
      )
      return
    }
    setValidationError(null)
    setViewState({ kind: 'loading', topic: trimmed })

    try {
      const result = await adapter.readTopic(trimmed)
      if (result.status === 'absent') {
        setViewState({ kind: 'absent', topic: trimmed })
      } else {
        setViewState({ kind: 'ready', page: result.page })
      }
    } catch (error) {
      const message =
        error instanceof DcApiError
          ? error.message
          : 'Could not read topic content from the server.'
      setViewState({ kind: 'error', topic: trimmed, message })
    }
  }

  return (
    <div className="space-y-4">
      <Card>
        <CardHeader>
          <CardTitle>Browse collected topic content</CardTitle>
          <CardDescription>
            Inspect stored positions, manifests, and parts for a topic.
          </CardDescription>
        </CardHeader>
        <CardContent className="space-y-4">
          <form onSubmit={handleBrowse} className="flex flex-col gap-3 sm:flex-row sm:items-end" noValidate>
            <div className="min-w-0 flex-1 space-y-1.5">
              <Label htmlFor="topic-content-input">Topic name</Label>
              <Input
                id="topic-content-input"
                value={topicInput}
                onChange={(e) => {
                  setTopicInput(e.target.value)
                  if (validationError) setValidationError(null)
                }}
                placeholder="acme-orders"
                aria-invalid={Boolean(validationError)}
                aria-describedby={validationError ? 'topic-content-error' : undefined}
              />
            </div>
            <Button type="submit" disabled={viewState.kind === 'loading'}>
              <Search className="h-4 w-4" aria-hidden="true" />
              <span>{viewState.kind === 'loading' ? 'Checking...' : 'Browse topic'}</span>
            </Button>
          </form>

          {validationError ? (
            <p id="topic-content-error" role="alert" className="text-sm text-destructive">
              {validationError}
            </p>
          ) : null}
        </CardContent>
      </Card>

      {viewState.kind === 'loading' ? (
        <StatePanel
          variant="loading"
          title={`Reading ${viewState.topic}`}
          description="Checking whether this dc server exposes topic content over HTTP."
        />
      ) : null}

      {viewState.kind === 'error' ? (
        <StatePanel
          variant="error"
          title={`Could not read ${viewState.topic}`}
          description={viewState.message}
        />
      ) : null}

      {viewState.kind === 'idle' || viewState.kind === 'absent' ? (
        <StatePanel
          variant="empty"
          title="Topic browsing is not yet exposed by this server"
          description={
            viewState.kind === 'absent'
              ? `This server returned 404 when reading "${viewState.topic}". Topic browsing over HTTP is not yet exposed. Use the dry run's stored preview in the Editor, or inspect the files written on disk when data.collector.dump.* is configured.`
              : "Topic browsing over HTTP is not yet exposed by this server. Right now, the dry run's stored preview in the Editor — or files written on disk via data.collector.dump.* — is the only way to inspect collected entries."
          }
          action={
            <Button asChild variant="outline" size="sm">
              <Link to="/editor">
                <Code2 className="h-4 w-4" aria-hidden="true" />
                <span>Open dry run in Editor</span>
                <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
              </Link>
            </Button>
          }
        />
      ) : null}

      {viewState.kind === 'ready' && viewState.page.locked ? (
        <Card>
          <CardHeader>
            <div className="flex flex-wrap items-center justify-between gap-2">
              <CardTitle className="flex items-center gap-2 font-mono text-base break-all">
                <Lock className="h-4 w-4 shrink-0" aria-hidden="true" />
                <span>{viewState.page.topic}</span>
              </CardTitle>
              <StatusBadge tone="warning" label="Locked" />
            </div>
            <CardDescription>
              This topic is encrypted. Its content cannot be decrypted or viewed in the operator UI.
            </CardDescription>
          </CardHeader>
        </Card>
      ) : null}

      {viewState.kind === 'ready' && !viewState.page.locked ? (
        <div className="space-y-4">
          {viewState.page.entries.length === 0 ? (
            <StatePanel
              variant="empty"
              title="No stored entries"
              description={`Topic "${viewState.page.topic}" currently has no messages to display.`}
            />
          ) : (
            viewState.page.entries.map((entry) => (
              <Card key={entry.position}>
                <CardHeader className="pb-3">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <CardTitle className="font-mono text-sm break-all">
                      Position {entry.position}
                    </CardTitle>
                    {entry.timestamp ? (
                      <span className="font-mono text-xs text-muted-foreground">{entry.timestamp}</span>
                    ) : null}
                  </div>
                </CardHeader>
                <CardContent className="space-y-3">
                  {entry.manifest ? (
                    <CodeBlock
                      label="Manifest"
                      text={JSON.stringify(entry.manifest, null, 2)}
                      maxHeightClass="max-h-48"
                    />
                  ) : null}
                  {entry.parts.map((part) => (
                    <div key={part.key} className="space-y-1.5">
                      <div className="flex flex-wrap items-center gap-2 text-xs text-muted-foreground">
                        <span className="font-mono font-semibold text-foreground">{part.key}</span>
                        {part.contentType ? <span>{part.contentType}</span> : null}
                        {typeof part.size === 'number' ? <span>{part.size} bytes</span> : null}
                        {part.sha256 ? <span className="font-mono break-all">sha256: {part.sha256}</span> : null}
                      </div>
                      {part.text !== null && part.text !== undefined ? (
                        <CodeBlock text={part.text} maxHeightClass="max-h-60" />
                      ) : (
                        <p className="text-xs text-muted-foreground">Binary or omitted body.</p>
                      )}
                    </div>
                  ))}
                </CardContent>
              </Card>
            ))
          )}
        </div>
      ) : null}
    </div>
  )
}
