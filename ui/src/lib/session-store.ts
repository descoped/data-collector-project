import type { TaskSettingsParams } from '@/api/types'
import type { AcmeSavedAnswer } from '@/generated/acme-gallery'

/**
 * Strictly in-memory session store (FR-25, FR-27, FR-47).
 *
 * Security invariant (FR-47):
 * NEVER writes specification text, parameters, or saved specs to
 * localStorage, sessionStorage, IndexedDB, or cookies.
 * Closing or reloading the tab discards everything held here.
 */

export interface RecordedRun {
  taskId: string | null
  specificationId: string
  specificationText: string
  settings: TaskSettingsParams
  startedAtMs: number
}

export interface SessionSavedSpec {
  id: string
  name: string
  text: string
  savedAtMs: number
}

export interface EditorDraftState {
  text: string
  label: string
  resumeNotice: string | null
  settings: TaskSettingsParams
  defaultFunction: string | null
  defaultArguments: Record<string, string | number | boolean>
  savedAnswers: AcmeSavedAnswer[]
}

type Listener = () => void

class SessionStore {
  private runsByTaskId = new Map<string, RecordedRun>()
  private runsBySpecId = new Map<string, RecordedRun>()
  private savedSpecs: SessionSavedSpec[] = []
  private editorDraft: EditorDraftState = {
    text: '',
    label: 'Untitled specification',
    resumeNotice: null,
    settings: {},
    defaultFunction: null,
    defaultArguments: {},
    savedAnswers: [],
  }
  private listeners = new Set<Listener>()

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

  // Editor draft (shared across Editor, Acme Gallery, Draft, and Run Again)
  getEditorDraft(): EditorDraftState {
    return this.editorDraft
  }

  setEditorDraft(patch: Partial<EditorDraftState>): void {
    this.editorDraft = { ...this.editorDraft, ...patch }
    this.emit()
  }

  loadIntoEditor(next: {
    text: string
    label?: string
    resumeNotice?: string | null
    settings?: TaskSettingsParams
    defaultFunction?: string | null
    defaultArguments?: Record<string, string | number | boolean>
    savedAnswers?: AcmeSavedAnswer[]
  }): void {
    this.editorDraft = {
      text: next.text,
      label: next.label ?? 'Untitled specification',
      resumeNotice: next.resumeNotice ?? null,
      settings: next.settings ?? {},
      defaultFunction: next.defaultFunction ?? null,
      defaultArguments: next.defaultArguments ?? {},
      savedAnswers: next.savedAnswers ?? [],
    }
    this.emit()
  }

  // Run-again records (FR-27)
  recordRun(run: RecordedRun): void {
    if (run.taskId) {
      this.runsByTaskId.set(run.taskId, run)
    }
    this.runsBySpecId.set(run.specificationId, run)
    this.emit()
  }

  getRecordedRun(taskId: string | null | undefined, specificationId?: string): RecordedRun | null {
    if (taskId && this.runsByTaskId.has(taskId)) {
      return this.runsByTaskId.get(taskId) ?? null
    }
    if (specificationId && this.runsBySpecId.has(specificationId)) {
      return this.runsBySpecId.get(specificationId) ?? null
    }
    return null
  }

  // In-memory session specification library (FR-25)
  listSavedSpecs(): SessionSavedSpec[] {
    return this.savedSpecs
  }

  saveSpec(name: string, text: string): SessionSavedSpec {
    const cleanName = name.trim() || 'Untitled'
    const existing = this.savedSpecs.find((s) => s.name === cleanName)
    if (existing) {
      const updated: SessionSavedSpec = { ...existing, text, savedAtMs: Date.now() }
      this.savedSpecs = [updated, ...this.savedSpecs.filter((s) => s.id !== existing.id)]
      this.emit()
      return updated
    }
    const created: SessionSavedSpec = {
      id: `${Date.now()}-${Math.random().toString(36).slice(2, 8)}`,
      name: cleanName,
      text,
      savedAtMs: Date.now(),
    }
    this.savedSpecs = [created, ...this.savedSpecs]
    this.emit()
    return created
  }

  deleteSavedSpec(id: string): void {
    this.savedSpecs = this.savedSpecs.filter((s) => s.id !== id)
    this.emit()
  }

  clearAll(): void {
    this.runsByTaskId.clear()
    this.runsBySpecId.clear()
    this.savedSpecs = []
    this.editorDraft = {
      text: '',
      label: 'Untitled specification',
      resumeNotice: null,
      settings: {},
      defaultFunction: null,
      defaultArguments: {},
      savedAnswers: [],
    }
    this.emit()
  }
}

export const sessionStore = new SessionStore()
