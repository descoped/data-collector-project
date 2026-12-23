import * as React from 'react'
import { useQuery } from '@tanstack/react-query'
import { Download } from 'lucide-react'
import { getTopicContent } from '@/api/endpoints'
import { DcApiError, type TopicContent, type TopicMessage } from '@/api/types'
import { Chip, JsonTree, Notice } from '@/components/shared'
import { Button } from '@/components/ui/button'
import { cn } from '@/lib/cn'

/** The most of a content the page reads to show it. The whole content is a download. */
const SHOWN_BYTES = 256 * 1024

type Reading = { kind: 'json'; value: unknown; text: string } | { kind: 'text'; text: string } | { kind: 'binary'; bytes: Uint8Array }

/** Whether a text holds a control character no text document has: a tab, a line feed and a carriage return aside. */
function hasControlCharacter(text: string): boolean {
  for (let index = 0; index < text.length; index++) {
    const code = text.charCodeAt(index)
    if (code < 32 && code !== 9 && code !== 10 && code !== 12 && code !== 13) return true
  }
  return false
}

function read(bytes: Uint8Array, content: TopicContent): Reading {
  let text: string
  try {
    text = new TextDecoder('utf-8', { fatal: true }).decode(bytes)
  } catch {
    // a text cut in the middle of a character still reads, a binary document does not
    const lenient = new TextDecoder('utf-8').decode(bytes)
    const broken = (lenient.match(/\uFFFD/g) ?? []).length
    if (broken > 2) return { kind: 'binary', bytes }
    text = lenient
  }
  if (hasControlCharacter(text.slice(0, 2000))) return { kind: 'binary', bytes }
  const type = (content.type ?? '').toLowerCase()
  if ((type.includes('json') || /^\s*[[{]/.test(text)) && bytes.length === content.bytes) {
    try {
      return { kind: 'json', value: JSON.parse(text) as unknown, text }
    } catch {
      return { kind: 'text', text }
    }
  }
  return { kind: 'text', text }
}

function hex(bytes: Uint8Array): string {
  const lines: string[] = []
  for (let offset = 0; offset < Math.min(bytes.length, 512); offset += 16) {
    const row = bytes.slice(offset, offset + 16)
    const cells = Array.from(row, (byte) => byte.toString(16).padStart(2, '0')).join(' ')
    const ascii = Array.from(row, (byte) => (byte >= 32 && byte < 127 ? String.fromCharCode(byte) : '.')).join('')
    lines.push(`${offset.toString(16).padStart(6, '0')}  ${cells.padEnd(47)}  ${ascii}`)
  }
  return lines.join('\n')
}

function size(count: number): string {
  if (count < 1024) return `${count} B`
  if (count < 1024 * 1024) return `${(count / 1024).toFixed(1)} KB`
  return `${(count / 1024 / 1024).toFixed(1)} MB`
}

function One({ topic, message, content }: { topic: string; message: TopicMessage; content: TopicContent }) {
  const [form, setForm] = React.useState<'tree' | 'text'>('tree')
  const [saving, setSaving] = React.useState(false)
  const query = useQuery({
    queryKey: ['topics', topic, 'content', message.id, content.key],
    queryFn: ({ signal }) => getTopicContent(topic, message.id, content.key, SHOWN_BYTES, signal),
    staleTime: Infinity,
    retry: false,
  })

  const save = async () => {
    setSaving(true)
    try {
      const whole = await getTopicContent(topic, message.id, content.key)
      const url = URL.createObjectURL(new Blob([whole as BlobPart], { type: 'application/octet-stream' }))
      const anchor = document.createElement('a')
      anchor.href = url
      anchor.download = `${message.position.replace(/[^A-Za-z0-9._-]+/g, '_')}.${content.key.replace(/[^A-Za-z0-9._-]+/g, '_')}`
      anchor.click()
      URL.revokeObjectURL(url)
    } finally {
      setSaving(false)
    }
  }

  if (query.isLoading) return <p className="text-ink-muted">Reading…</p>
  if (query.isError || !query.data) {
    const refused = query.error instanceof DcApiError && query.error.kind === 'forbidden'
    return (
      <Notice tone={refused ? 'warn' : 'danger'} title={refused ? 'This server does not show encrypted content' : 'The content could not be read'}>
        {refused ? (
          <>
            The topic is encrypted. Its operator allows reading it here with{' '}
            <span className="font-mono">data.collector.content.browse.encrypted</span>.
          </>
        ) : query.error instanceof DcApiError ? (
          (query.error.serverMessage ?? query.error.message)
        ) : null}
      </Notice>
    )
  }

  const reading = read(query.data, content)
  const cut = query.data.length < content.bytes

  return (
    <div className="flex min-h-0 flex-col gap-2">
      <div className="flex flex-wrap items-center gap-2">
        <Chip>{content.type ?? 'no type'}</Chip>
        <span className="num text-xs text-ink-faint">{size(content.bytes)}</span>
        {cut ? <Chip tone="warn">first {size(query.data.length)} shown</Chip> : null}
        {reading.kind === 'json' ? (
          <div className="ml-2 flex overflow-hidden rounded-sm border border-line text-xs" role="group" aria-label="Show as">
            {(['tree', 'text'] as const).map((choice) => (
              <button
                key={choice}
                type="button"
                aria-pressed={form === choice}
                onClick={() => setForm(choice)}
                className={cn('px-2 py-0.5', form === choice ? 'bg-teal-wash text-accent-foreground' : 'text-ink-muted hover:bg-sunken')}
              >
                {choice}
              </button>
            ))}
          </div>
        ) : null}
        <Button type="button" variant="ghost" size="sm" className="ml-auto" disabled={saving} onClick={() => void save()}>
          <Download className="h-4 w-4" aria-hidden="true" />
          Download
        </Button>
      </div>

      <div className="min-h-0 overflow-auto rounded-md border border-line bg-surface px-2">
        {reading.kind === 'json' && form === 'tree' ? (
          <JsonTree value={reading.value} />
        ) : reading.kind === 'binary' ? (
          <pre className="py-2 font-mono text-xs leading-5 text-ink-muted">{hex(reading.bytes)}</pre>
        ) : (
          <pre className="whitespace-pre-wrap break-words py-2 font-mono text-xs leading-5 text-ink">
            {reading.kind === 'json' ? JSON.stringify(reading.value, null, 2) : reading.text}
          </pre>
        )}
      </div>
      {reading.kind === 'binary' ? (
        <p className="text-xs text-ink-faint">Not text. The first bytes are shown; download it to open it.</p>
      ) : null}
    </div>
  )
}

/**
 * What one message of a topic holds: each content under its key, the document the source gave and the manifest dc
 * wrote beside it. A content is read as bytes and shown as text, never run or drawn as a page.
 */
export function ContentView({ topic, message }: { topic: string; message: TopicMessage }) {
  const preferred =
    message.contents.find((content) => !/manifest/i.test(content.key))?.key ?? message.contents[0]?.key ?? null
  const [key, setKey] = React.useState<string | null>(preferred)
  const content = message.contents.find((candidate) => candidate.key === key) ?? message.contents[0]

  return (
    <div className="flex h-full min-h-0 flex-col">
      <div className="border-b border-line px-4 py-3">
        <div className="eyebrow">Position</div>
        <div className="mt-0.5 break-all font-mono text-[0.9375rem] font-medium text-ink">{message.position}</div>
        <div className="num mt-0.5 text-xs text-ink-faint">
          {new Date(message.timestamp).toLocaleString()} · <span className="font-mono">{message.id}</span>
        </div>
      </div>
      {message.contents.length === 0 ? (
        <p className="p-4 text-ink-muted">This message holds no content.</p>
      ) : (
        <>
          <div role="tablist" aria-label="Contents" className="flex shrink-0 flex-wrap border-b border-line bg-surface px-2">
            {message.contents.map((candidate) => (
              <button
                key={candidate.key}
                type="button"
                role="tab"
                aria-selected={candidate.key === content?.key}
                onClick={() => setKey(candidate.key)}
                className={cn(
                  '-mb-px border-b-2 px-2.5 py-2 font-mono text-[0.8125rem]',
                  candidate.key === content?.key
                    ? 'border-teal text-ink'
                    : 'border-transparent text-ink-muted hover:text-ink',
                )}
              >
                {candidate.key}
              </button>
            ))}
          </div>
          <div className="min-h-0 flex-1 overflow-y-auto p-3">
            {content ? <One key={`${message.id}-${content.key}`} topic={topic} message={message} content={content} /> : null}
          </div>
        </>
      )}
    </div>
  )
}
