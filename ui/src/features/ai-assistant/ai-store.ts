import type {
  AiChatPayload,
  AiHealthResponse,
  AiProposal,
  AiUploadedDocMeta,
  ReasoningEffort,
} from '@/api/ai-client'
import type { Diagnostic } from '@/api/types'

/**
 * Strictly in-memory AI Assistant workbench store (FR-47).
 * NEVER writes chat turns, prompts, specs, or uploaded docs to localStorage,
 * sessionStorage, IndexedDB, or cookies. Cleared automatically on Disconnect.
 */

export interface AiToolTraceItem {
  readonly id: string
  readonly name: string
  readonly status: 'running' | 'ok' | 'error'
  readonly durationMs?: number
  readonly summary?: string
}

export interface AiChatMessage {
  readonly id: string
  readonly role: 'user' | 'assistant'
  readonly text: string
  readonly thinking?: string
  readonly toolTrace?: readonly AiToolTraceItem[]
  readonly proposals?: readonly AiProposal[]
  readonly model?: string
  readonly usage?: {
    /** Each count is null when the provider reported none. */
    readonly inputTokens: number | null
    readonly outputTokens: number | null
    readonly cachedTokens: number | null
    readonly rounds: number
  }
  readonly error?: string
  readonly streaming?: boolean
}

export interface AiTriggerRequest {
  readonly id: string
  readonly prompt: string
  readonly autoSend?: boolean
  readonly contextOverride?: AiChatPayload['context']
}

export interface AiAssistantState {
  readonly reachable: boolean
  readonly available: boolean
  readonly health: AiHealthResponse | null
  readonly open: boolean
  readonly messages: readonly AiChatMessage[]
  readonly selectedModel: string | null
  readonly selectedReasoning: ReasoningEffort | null
  readonly attachedDocs: readonly AiUploadedDocMeta[]
  readonly includeEditorSpec: boolean
  readonly editorDiagnostics: readonly Diagnostic[]
  readonly pendingTrigger: AiTriggerRequest | null
}

type Listener = () => void
type ApplyEditFn = (nextSpec: string) => void

class AiAssistantStore {
  private state: AiAssistantState = {
    reachable: false,
    available: false,
    health: null,
    open: false,
    messages: [],
    selectedModel: null,
    selectedReasoning: null,
    attachedDocs: [],
    includeEditorSpec: true,
    editorDiagnostics: [],
    pendingTrigger: null,
  }
  private listeners = new Set<Listener>()
  private applyEditHandler: ApplyEditFn | null = null

  subscribe(listener: Listener): () => void {
    this.listeners.add(listener)
    return () => {
      this.listeners.delete(listener)
    }
  }

  private emit(): void {
    for (const listener of this.listeners) {
      listener()
    }
  }

  getState(): AiAssistantState {
    return this.state
  }

  setHealth(health: AiHealthResponse | null): void {
    const reachable = Boolean(health && (health.status === 'UP' || health.status === 'UNCONFIGURED'))
    const available = Boolean(health && health.status === 'UP' && health.configured)
    if (this.state.reachable === reachable && this.state.available === available && this.state.health === health) return
    this.state = { ...this.state, reachable, available, health }
    this.emit()
  }

  setOpen(open: boolean): void {
    if (this.state.open === open) return
    this.state = { ...this.state, open }
    this.emit()
  }

  toggleOpen(): void {
    this.setOpen(!this.state.open)
  }

  setModelSelection(model: string | null, reasoning?: ReasoningEffort | null): void {
    this.state = {
      ...this.state,
      selectedModel: model,
      ...(reasoning !== undefined ? { selectedReasoning: reasoning } : {}),
    }
    this.emit()
  }

  setIncludeEditorSpec(include: boolean): void {
    this.state = { ...this.state, includeEditorSpec: include }
    this.emit()
  }

  setEditorDiagnostics(diagnostics: readonly Diagnostic[]): void {
    this.state = { ...this.state, editorDiagnostics: diagnostics }
    this.emit()
  }

  addAttachedDoc(doc: AiUploadedDocMeta): void {
    this.state = {
      ...this.state,
      attachedDocs: [...this.state.attachedDocs, doc],
    }
    this.emit()
  }

  removeAttachedDoc(docId: string): void {
    this.state = {
      ...this.state,
      attachedDocs: this.state.attachedDocs.filter((d) => d.docId !== docId),
    }
    this.emit()
  }

  setMessages(updater: (prev: readonly AiChatMessage[]) => readonly AiChatMessage[]): void {
    this.state = { ...this.state, messages: updater(this.state.messages) }
    this.emit()
  }

  clearConversation(): void {
    this.state = { ...this.state, messages: [], pendingTrigger: null }
    this.emit()
  }

  openWithPrompt(trigger: Omit<AiTriggerRequest, 'id'>): void {
    this.state = {
      ...this.state,
      open: true,
      pendingTrigger: {
        ...trigger,
        id: `${Date.now()}-${Math.random().toString(36).slice(2, 8)}`,
      },
    }
    this.emit()
  }

  consumePendingTrigger(id: string): void {
    if (this.state.pendingTrigger?.id !== id) return
    this.state = { ...this.state, pendingTrigger: null }
    this.emit()
  }

  registerApplyEditHandler(fn: ApplyEditFn | null): void {
    this.applyEditHandler = fn
  }

  getApplyEditHandler(): ApplyEditFn | null {
    return this.applyEditHandler
  }

  resetAll(): void {
    this.state = {
      reachable: false,
      available: false,
      health: null,
      open: false,
      messages: [],
      selectedModel: null,
      selectedReasoning: null,
      attachedDocs: [],
      includeEditorSpec: true,
      editorDiagnostics: [],
      pendingTrigger: null,
    }
    this.emit()
  }
}

export const aiStore = new AiAssistantStore()
