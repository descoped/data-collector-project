import * as React from 'react'
import {
  AlertCircle,
  Brain,
  CheckCircle2,
  ChevronDown,
  ChevronRight,
  FileCode2,
  Loader2,
  Paperclip,
  RotateCcw,
  Send,
  Sparkles,
  Square,
  X,
} from 'lucide-react'
import {
  deleteAiDoc,
  streamAiChat,
  uploadAiDoc,
  type AiChatPayload,
  type AiHealthResponse,
  type ReasoningEffort,
} from '@/api/ai-client'
import { CodeBlock } from '@/components/shared/CodeBlock'
import { Button } from '@/components/ui/button'
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from '@/components/ui/collapsible'
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select'
import { Sheet, SheetContent, SheetDescription, SheetTitle } from '@/components/ui/sheet'
import { Textarea } from '@/components/ui/textarea'
import { sessionStore, type EditorDraftState } from '@/lib/session-store'
import { aiStore, type AiAssistantState, type AiChatMessage, type AiToolTraceItem } from './ai-store'
import { MarkdownView } from './MarkdownView'
import { ProposalCards } from './ProposalCards'

const MAX_UPLOAD_BYTES = 16 * 1024 * 1024

const STARTER_PROMPTS = [
  { label: 'Review & harden current spec', prompt: 'Review my current specification, check for missing limits, stable keys, or secret-binding issues, and validate it.' },
  { label: 'Generate from API doc', prompt: 'Inspect my attached API document and build a validated dc specification with pagination and stable keys.' },
  { label: 'Add OAuth login', prompt: 'Add an OAuth client-credentials login to my current specification using secret references and list the required operator bindings.' },
  { label: 'Diagnose failed run', prompt: 'Check dc server health and worker-history for any recent failed runs or blocked hosts and explain the root cause and fix.' },
] as const

function ThinkingBlock({ text, streaming }: { text: string; streaming?: boolean }) {
  const [open, setOpen] = React.useState(false)
  if (!text.trim()) return null

  return (
    <Collapsible open={open} onOpenChange={setOpen}>
      <CollapsibleTrigger asChild>
        <button
          type="button"
          className="inline-flex items-center gap-1.5 rounded-md border border-border/80 bg-muted/40 px-2 py-1 text-xs text-muted-foreground hover:bg-muted cursor-pointer"
        >
          <Brain className="h-3.5 w-3.5 text-primary shrink-0" aria-hidden="true" />
          <span>{streaming ? 'Reasoning...' : 'Reasoning'}</span>
          {open ? (
            <ChevronDown className="h-3 w-3 shrink-0" aria-hidden="true" />
          ) : (
            <ChevronRight className="h-3 w-3 shrink-0" aria-hidden="true" />
          )}
        </button>
      </CollapsibleTrigger>
      <CollapsibleContent className="mt-1.5 rounded-md border border-border/70 bg-muted/30 p-2.5 text-xs whitespace-pre-wrap text-muted-foreground max-h-48 overflow-y-auto">
        {text}
      </CollapsibleContent>
    </Collapsible>
  )
}

function ToolTraceList({ items }: { items: readonly AiToolTraceItem[] }) {
  if (items.length === 0) return null
  return (
    <ul className="space-y-1" aria-label="Verification steps">
      {items.map((item) => (
        <li
          key={item.id}
          className="flex items-center gap-1.5 rounded-md border border-border/70 bg-muted/30 px-2 py-1 text-xs text-muted-foreground"
        >
          {item.status === 'running' ? (
            <Loader2 className="h-3.5 w-3.5 animate-spin text-primary shrink-0" aria-hidden="true" />
          ) : item.status === 'ok' ? (
            <CheckCircle2 className="h-3.5 w-3.5 text-emerald-700 dark:text-emerald-400 shrink-0" aria-hidden="true" />
          ) : (
            <AlertCircle className="h-3.5 w-3.5 text-red-700 dark:text-red-400 shrink-0" aria-hidden="true" />
          )}
          <span className="min-w-0 flex-1 truncate">{item.summary ?? `Running ${item.name}...`}</span>
          {item.durationMs !== undefined ? (
            <span className="shrink-0 font-mono text-[11px] text-muted-foreground">{item.durationMs}ms</span>
          ) : null}
        </li>
      ))}
    </ul>
  )
}

export interface AiAssistantDrawerProps {
  health: AiHealthResponse
}

export function AiAssistantDrawer({ health }: AiAssistantDrawerProps) {
  const [aiState, setAiState] = React.useState<AiAssistantState>(() => aiStore.getState())
  const [editorDraft, setEditorDraft] = React.useState<EditorDraftState>(() => sessionStore.getEditorDraft())
  const [input, setInput] = React.useState('')
  const [uploading, setUploading] = React.useState(false)
  const [uploadError, setUploadError] = React.useState<string | null>(null)
  const [liveStatus, setLiveStatus] = React.useState('')

  const abortRef = React.useRef<AbortController | null>(null)
  const fileInputRef = React.useRef<HTMLInputElement | null>(null)
  const scrollEndRef = React.useRef<HTMLDivElement | null>(null)

  React.useEffect(() => aiStore.subscribe(() => setAiState(aiStore.getState())), [])
  React.useEffect(() => sessionStore.subscribe(() => setEditorDraft(sessionStore.getEditorDraft())), [])

  const isStreaming = aiState.messages.some((m) => m.streaming)
  const activeModelId = aiState.selectedModel ?? health.defaultModel ?? health.models[0]?.id ?? ''
  const activeModel = health.models.find((m) => m.id === activeModelId) ?? health.models[0]
  const activeReasoning: ReasoningEffort =
    aiState.selectedReasoning && activeModel?.supportedReasoning.includes(aiState.selectedReasoning)
      ? aiState.selectedReasoning
      : activeModel?.defaultReasoning ?? health.defaultReasoning

  const sendMessage = React.useCallback(
    async (promptText: string, contextOverride?: AiChatPayload['context']) => {
      const clean = promptText.trim()
      if (!clean) return
      abortRef.current?.abort()

      const snapshot = aiStore.getState()
      const draft = sessionStore.getEditorDraft()

      const userMsg: AiChatMessage = {
        id: `u-${Date.now()}`,
        role: 'user',
        text: clean,
      }
      const assistantId = `a-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`
      const assistantPlaceholder: AiChatMessage = {
        id: assistantId,
        role: 'assistant',
        text: '',
        thinking: '',
        toolTrace: [],
        proposals: [],
        model: activeModelId || undefined,
        streaming: true,
      }

      const historyTurns = [
        ...snapshot.messages
          .filter((m) => !m.streaming && m.text.trim().length > 0)
          .map((m) => ({ role: m.role, text: m.text })),
        { role: 'user' as const, text: clean },
      ]

      aiStore.setMessages((prev) => [...prev, userMsg, assistantPlaceholder])
      setInput('')
      setLiveStatus('AI assistant is working...')

      const controller = new AbortController()
      abortRef.current = controller

      const mergedContext: AiChatPayload['context'] = {
        ...(snapshot.includeEditorSpec && draft.text.trim()
          ? {
              spec: draft.text,
              specLabel: draft.label,
              diagnostics: snapshot.editorDiagnostics,
            }
          : {}),
        ...(snapshot.attachedDocs.length > 0
          ? { docIds: snapshot.attachedDocs.map((d) => d.docId) }
          : {}),
        ...contextOverride,
      }

      const updateAssistant = (updater: (m: AiChatMessage) => AiChatMessage) => {
        aiStore.setMessages((prev) => prev.map((m) => (m.id === assistantId ? updater(m) : m)))
      }

      try {
        await streamAiChat(
          {
            model: activeModelId || undefined,
            reasoning: activeReasoning,
            turns: historyTurns,
            context: mergedContext,
          },
          (ev) => {
            switch (ev.event) {
              case 'meta':
                updateAssistant((m) => ({ ...m, model: ev.data.model }))
                break
              case 'thinking_delta':
                updateAssistant((m) => ({ ...m, thinking: (m.thinking ?? '') + ev.data.text }))
                break
              case 'text_delta':
                updateAssistant((m) => ({ ...m, text: m.text + ev.data.text }))
                break
              case 'tool_start':
                updateAssistant((m) => ({
                  ...m,
                  toolTrace: [
                    ...(m.toolTrace ?? []),
                    { id: ev.data.id, name: ev.data.name, status: 'running' },
                  ],
                }))
                break
              case 'tool_end':
                updateAssistant((m) => ({
                  ...m,
                  toolTrace: (m.toolTrace ?? []).map((t) =>
                    t.id === ev.data.id
                      ? {
                          ...t,
                          status: ev.data.ok ? 'ok' : 'error',
                          durationMs: ev.data.durationMs,
                          summary: ev.data.summary,
                        }
                      : t,
                  ),
                }))
                setLiveStatus(ev.data.summary)
                break
              case 'proposal':
                updateAssistant((m) => ({
                  ...m,
                  proposals: [...(m.proposals ?? []), ev.data],
                }))
                break
              case 'usage':
                updateAssistant((m) => ({ ...m, usage: ev.data }))
                break
              case 'error':
                updateAssistant((m) => ({ ...m, error: ev.data.message, streaming: false }))
                setLiveStatus(ev.data.message)
                break
              case 'done':
                updateAssistant((m) => ({ ...m, streaming: false }))
                setLiveStatus('AI response complete.')
                break
            }
          },
          controller.signal,
        )
        updateAssistant((m) => ({ ...m, streaming: false }))
      } catch (err) {
        if (err instanceof DOMException && err.name === 'AbortError') {
          updateAssistant((m) => ({ ...m, streaming: false }))
          setLiveStatus('Stopped generation.')
          return
        }
        const message = err instanceof Error ? err.message : 'Failed to reach AI assistant.'
        updateAssistant((m) => ({ ...m, error: message, streaming: false }))
        setLiveStatus(message)
      } finally {
        if (abortRef.current === controller) {
          abortRef.current = null
        }
      }
    },
    [activeModelId, activeReasoning],
  )

  // Process contextual triggers opened from DiagnosticsPanel, TaskDetailPage, HostsPage, DraftPage, etc.
  React.useEffect(() => {
    const trigger = aiState.pendingTrigger
    if (!trigger || !aiState.open) return
    aiStore.consumePendingTrigger(trigger.id)
    const timer = window.setTimeout(() => {
      if (trigger.autoSend !== false) {
        void sendMessage(trigger.prompt, trigger.contextOverride)
      } else {
        setInput(trigger.prompt)
      }
    }, 0)
    return () => window.clearTimeout(timer)
  }, [aiState.pendingTrigger, aiState.open, sendMessage])

  // Auto-scroll when messages arrive
  React.useEffect(() => {
    if (aiState.open) {
      scrollEndRef.current?.scrollIntoView({ behavior: 'smooth', block: 'end' })
    }
  }, [aiState.messages.length, aiState.open])

  const handleStop = () => {
    abortRef.current?.abort()
  }

  const handleFileUpload = async (event: React.ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0]
    event.target.value = ''
    if (!file) return
    setUploadError(null)
    if (file.size > MAX_UPLOAD_BYTES) {
      setUploadError('Document exceeds the 16 MiB limit.')
      return
    }
    setUploading(true)
    try {
      const content = await file.text()
      const meta = await uploadAiDoc(file.name, content)
      aiStore.addAttachedDoc(meta)
      setLiveStatus(`Attached ${meta.name}`)
    } catch (err) {
      setUploadError(err instanceof Error ? err.message : 'Could not attach document.')
    } finally {
      setUploading(false)
    }
  }

  const handleRemoveDoc = (docId: string) => {
    aiStore.removeAttachedDoc(docId)
    void deleteAiDoc(docId)
  }

  return (
    <Sheet open={aiState.open} onOpenChange={(open) => aiStore.setOpen(open)}>
      <SheetContent
        side="right"
        className="flex h-full w-full max-w-[100vw] flex-col gap-0 p-0 sm:max-w-xl"
      >
        {/* Header */}
        <div className="space-y-2.5 border-b border-border px-4 py-3.5 pr-11">
          <div className="flex items-center justify-between gap-2">
            <SheetTitle className="flex items-center gap-2 text-base font-semibold">
              <Sparkles className="h-4 w-4 text-primary shrink-0" aria-hidden="true" />
              <span>dc AI Assistant</span>
            </SheetTitle>
            <Button
              type="button"
              variant="ghost"
              size="sm"
              className="h-7 px-2 text-xs"
              disabled={isStreaming || aiState.messages.length === 0}
              onClick={() => aiStore.clearConversation()}
            >
              <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" />
              <span>New chat</span>
            </Button>
          </div>
          <SheetDescription className="text-xs text-muted-foreground">
            Grounded on dc&apos;s live grammar and validator. Chat stays in memory for this tab only.
          </SheetDescription>

          {/* Model & reasoning selector */}
          {health.configured ? (
            <div className="grid grid-cols-1 gap-2 sm:grid-cols-[minmax(0,1fr)_8.5rem]">
              <Select
                value={activeModelId}
                onValueChange={(nextId) => {
                  const picked = health.models.find((m) => m.id === nextId)
                  aiStore.setModelSelection(nextId, picked?.defaultReasoning ?? null)
                }}
              >
                <SelectTrigger className="h-8 text-xs" aria-label="Select LLM model">
                  <SelectValue placeholder="Choose model" />
                </SelectTrigger>
                <SelectContent>
                  {health.models.map((model) => (
                    <SelectItem key={model.id} value={model.id} className="text-xs">
                      {model.displayName} ({model.providerId})
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>

              <Select
                value={activeReasoning}
                onValueChange={(next) => aiStore.setModelSelection(activeModelId, next as ReasoningEffort)}
              >
                <SelectTrigger className="h-8 text-xs" aria-label="Reasoning effort">
                  <SelectValue placeholder="Reasoning" />
                </SelectTrigger>
                <SelectContent>
                  {(activeModel?.supportedReasoning ?? ['low']).map((level) => (
                    <SelectItem key={level} value={level} className="text-xs">
                      Reasoning: {level}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </div>
          ) : null}
        </div>

        {/* Polite screen-reader announcements */}
        <div role="status" aria-live="polite" className="sr-only">
          {liveStatus}
        </div>

        {/* Conversation feed */}
        <div className="min-h-0 flex-1 overflow-y-auto px-4 py-4 space-y-4">
          {!health.configured ? (
            <div className="space-y-3 rounded-lg border border-amber-700/40 bg-amber-50 p-4 text-sm text-amber-950 dark:border-amber-400/40 dark:bg-amber-950/40 dark:text-amber-100">
              <div className="font-semibold">AI sidecar is running — no LLM provider key configured yet</div>
              <p className="text-xs leading-relaxed">
                Keep API keys outside the repository and strictly server-side (never in the browser). Save a key file
                under <code className="font-mono">~/.config/dc/secrets/</code> (such as{' '}
                <code className="font-mono">anthropic-api-key</code> or{' '}
                <code className="font-mono">openai-api-key</code>, mode <code className="font-mono">600</code>) or
                export <code className="font-mono">ANTHROPIC_API_KEY</code> /{' '}
                <code className="font-mono">OPENAI_API_KEY</code>, then recreate the sidecar container:
              </p>
              <CodeBlock
                text={`mkdir -p ~/.config/dc/secrets && chmod 700 ~/.config/dc/secrets\n# Place anthropic-api-key and/or openai-api-key (chmod 600), then:\ndocker compose --project-directory data-collector-server \\\n  -f data-collector-server/compose.yaml \\\n  -f data-collector-server/compose.acme.yaml \\\n  -f data-collector-server/compose.ui.yaml \\\n  -f data-collector-server/compose.ai.yaml \\\n  up -d --force-recreate ai-assistant`}
              />
              <p className="text-xs">Then reload this page — models from your configured provider(s) appear automatically.</p>
            </div>
          ) : aiState.messages.length === 0 ? (
            <div className="space-y-4 py-2">
              <div className="rounded-lg border border-border bg-muted/30 p-3.5 text-sm text-muted-foreground">
                Ask me to generate a specification from an OpenAPI/OData/AsciiDoc/Markdown doc, fix validation or
                dry-run query errors, add OAuth or host limits, or diagnose a failed task.
              </div>
              <div className="space-y-1.5">
                <div className="text-xs font-medium text-muted-foreground">Quick starts</div>
                <div className="flex flex-wrap gap-1.5">
                  {STARTER_PROMPTS.map((starter) => (
                    <Button
                      key={starter.label}
                      type="button"
                      variant="outline"
                      size="sm"
                      className="h-auto py-1.5 text-xs"
                      onClick={() => void sendMessage(starter.prompt)}
                    >
                      {starter.label}
                    </Button>
                  ))}
                </div>
              </div>
            </div>
          ) : (
            aiState.messages.map((msg) => (
              <div
                key={msg.id}
                className={
                  msg.role === 'user'
                    ? 'ml-6 rounded-lg bg-primary px-3.5 py-2.5 text-sm text-primary-foreground whitespace-pre-wrap break-words'
                    : 'space-y-2.5'
                }
              >
                {msg.role === 'user' ? (
                  msg.text
                ) : (
                  <>
                    {msg.thinking ? <ThinkingBlock text={msg.thinking} streaming={msg.streaming} /> : null}
                    {msg.toolTrace && msg.toolTrace.length > 0 ? (
                      <ToolTraceList items={msg.toolTrace} />
                    ) : null}
                    {msg.text ? <MarkdownView content={msg.text} /> : null}
                    {msg.streaming && !msg.text && !(msg.toolTrace && msg.toolTrace.length > 0) ? (
                      <div className="flex items-center gap-2 text-xs text-muted-foreground">
                        <Loader2 className="h-3.5 w-3.5 animate-spin" aria-hidden="true" />
                        <span>Thinking...</span>
                      </div>
                    ) : null}
                    {msg.proposals && msg.proposals.length > 0 ? (
                      <ProposalCards proposals={msg.proposals} />
                    ) : null}
                    {msg.error ? (
                      <div
                        role="alert"
                        className="flex items-start gap-2 rounded-md border border-red-700/40 bg-red-50 p-2.5 text-xs text-red-950 dark:border-red-400/40 dark:bg-red-950/40 dark:text-red-100"
                      >
                        <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                        <span>{msg.error}</span>
                      </div>
                    ) : null}
                    {msg.usage ? (
                      <div className="flex flex-wrap items-center gap-2 text-[11px] font-mono text-muted-foreground">
                        {msg.model ? <span>{msg.model}</span> : null}
                        <span>in {msg.usage.inputTokens}</span>
                        <span>out {msg.usage.outputTokens}</span>
                        {msg.usage.cachedTokens > 0 ? (
                          <span className="text-emerald-800 dark:text-emerald-300">
                            cached {msg.usage.cachedTokens}
                          </span>
                        ) : null}
                      </div>
                    ) : null}
                  </>
                )}
              </div>
            ))
          )}
          <div ref={scrollEndRef} />
        </div>

        {/* Context pills & composer */}
        <div className="space-y-2 border-t border-border bg-card px-4 py-3">
          {/* Live context pills */}
          <div className="flex flex-wrap items-center gap-1.5">
            {editorDraft.text.trim() ? (
              <button
                type="button"
                onClick={() => aiStore.setIncludeEditorSpec(!aiState.includeEditorSpec)}
                className={`inline-flex items-center gap-1 rounded-full border px-2 py-0.5 text-[11px] cursor-pointer ${
                  aiState.includeEditorSpec
                    ? 'border-primary/40 bg-primary/10 text-foreground'
                    : 'border-border bg-muted/40 text-muted-foreground line-through'
                }`}
                title="Toggle sending active editor specification with your next message"
              >
                <FileCode2 className="h-3 w-3 shrink-0" aria-hidden="true" />
                <span className="max-w-[10rem] truncate">{editorDraft.label}</span>
                {aiState.editorDiagnostics.length > 0 ? (
                  <span className="font-mono">({aiState.editorDiagnostics.length})</span>
                ) : null}
              </button>
            ) : null}

            {aiState.attachedDocs.map((doc) => (
              <span
                key={doc.docId}
                className="inline-flex items-center gap-1 rounded-full border border-border bg-muted/60 px-2 py-0.5 text-[11px] text-foreground"
                title={doc.summary}
              >
                <Paperclip className="h-3 w-3 shrink-0" aria-hidden="true" />
                <span className="max-w-[9rem] truncate">{doc.name}</span>
                <button
                  type="button"
                  onClick={() => handleRemoveDoc(doc.docId)}
                  className="rounded-full p-0.5 hover:bg-muted cursor-pointer"
                  aria-label={`Remove ${doc.name}`}
                >
                  <X className="h-2.5 w-2.5" aria-hidden="true" />
                </button>
              </span>
            ))}

            <input
              ref={fileInputRef}
              type="file"
              accept=".yaml,.yml,.json,.xml,.adoc,.asciidoc,.md,.txt"
              onChange={(e) => void handleFileUpload(e)}
              className="sr-only"
              aria-label="Attach API document or sample"
            />
            <Button
              type="button"
              variant="ghost"
              size="sm"
              className="h-6 px-2 text-[11px]"
              disabled={uploading}
              onClick={() => fileInputRef.current?.click()}
            >
              <Paperclip className="h-3 w-3" aria-hidden="true" />
              <span>{uploading ? 'Attaching...' : 'Attach doc / sample'}</span>
            </Button>
          </div>

          {uploadError ? (
            <div role="alert" className="text-xs text-red-700 dark:text-red-300">
              {uploadError}
            </div>
          ) : null}

          <form
            onSubmit={(e) => {
              e.preventDefault()
              if (!isStreaming) void sendMessage(input)
            }}
            className="flex items-end gap-2"
          >
            <Textarea
              value={input}
              onChange={(e) => setInput(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === 'Enter' && !e.shiftKey) {
                  e.preventDefault()
                  if (!isStreaming && input.trim()) {
                    void sendMessage(input)
                  }
                }
              }}
              placeholder={
                health.configured
                  ? 'Ask dc AI Assistant... (Enter to send, Shift+Enter for newline)'
                  : 'Configure OPENAI_API_KEY or ANTHROPIC_API_KEY on ai-assistant to chat'
              }
              aria-label="Message dc AI Assistant"
              disabled={!health.configured}
              rows={2}
              className="min-h-[3.25rem] max-h-36 flex-1 resize-none text-sm"
            />
            {isStreaming ? (
              <Button type="button" variant="destructive" size="icon" onClick={handleStop} aria-label="Stop generation">
                <Square className="h-4 w-4" aria-hidden="true" />
              </Button>
            ) : (
              <Button type="submit" size="icon" disabled={!health.configured || !input.trim()} aria-label="Send message">
                <Send className="h-4 w-4" aria-hidden="true" />
              </Button>
            )}
          </form>
        </div>
      </SheetContent>
    </Sheet>
  )
}
