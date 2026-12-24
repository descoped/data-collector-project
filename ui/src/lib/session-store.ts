import type { TaskSettingsParams } from '@/api/types'
import type { AcmeSavedAnswer } from '@/generated/acme-gallery'

/**
 * The text open in the workbench, in memory: what the author is writing, the stored specification it was opened
 * from or saved as, the samples of the source's answers, and the form of a guided start.
 *
 * Nothing here is written to localStorage, sessionStorage, IndexedDB or a cookie. A text is kept by saving it to the
 * server (PUT /specifications/<name>); a reload of the tab drops what was not saved.
 */

/**
 * An answer of a source to build on and to try a page against: one of the gallery's, one fetched, or one pasted. An
 * answer that is not text has its bytes in base64 and an empty body.
 */
export type SampleAnswer = AcmeSavedAnswer & { bodyBase64?: string }

export interface RecordedRun {
  taskId: string | null
  specificationId: string
  specificationText: string
  settings: TaskSettingsParams
  startedAtMs: number
}

/** The stored specification the open text belongs to: its name, and the etag and text it had when last read or saved. */
export interface StoredIdentity {
  name: string
  etag: string
  text: string
}

/** The form of a guided start: which way the source gives its data, and what the author has filled in. */
export interface GuideState {
  way: string
  form: Record<string, string | number | boolean>
  /** The author changed the text by hand: the text is the truth now, and the form no longer writes it. */
  detached: boolean
}

export interface EditorDraftState {
  text: string
  label: string
  resumeNotice: string | null
  settings: TaskSettingsParams
  defaultFunction: string | null
  defaultArguments: Record<string, string | number | boolean>
  savedAnswers: SampleAnswer[]
  stored: StoredIdentity | null
  guide: GuideState | null
}

const EMPTY_DRAFT: EditorDraftState = {
  text: '',
  label: 'Untitled specification',
  resumeNotice: null,
  settings: {},
  defaultFunction: null,
  defaultArguments: {},
  savedAnswers: [],
  stored: null,
  guide: null,
}

type Listener = () => void

class SessionStore {
  private runsByTaskId = new Map<string, RecordedRun>()
  private runsBySpecId = new Map<string, RecordedRun>()
  private editorDraft: EditorDraftState = EMPTY_DRAFT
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
    savedAnswers?: SampleAnswer[]
    stored?: StoredIdentity | null
    guide?: GuideState | null
  }): void {
    this.editorDraft = {
      text: next.text,
      label: next.label ?? 'Untitled specification',
      resumeNotice: next.resumeNotice ?? null,
      settings: next.settings ?? {},
      defaultFunction: next.defaultFunction ?? null,
      defaultArguments: next.defaultArguments ?? {},
      savedAnswers: next.savedAnswers ?? [],
      stored: next.stored ?? null,
      guide: next.guide ?? null,
    }
    this.emit()
  }

  /** Whether the open text differs from what the server stores under its name, or was never saved. */
  isDirty(): boolean {
    const draft = this.editorDraft
    if (!draft.text.trim()) return false
    return draft.stored === null || draft.stored.text !== draft.text
  }

  /** Adds a sample of the source's answer, newest first, and makes it the one a dry run starts with. */
  addSample(sample: SampleAnswer): void {
    this.editorDraft = {
      ...this.editorDraft,
      savedAnswers: [sample, ...this.editorDraft.savedAnswers.filter((answer) => answer.id !== sample.id)],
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

  clearAll(): void {
    this.runsByTaskId.clear()
    this.runsBySpecId.clear()
    this.editorDraft = EMPTY_DRAFT
    this.emit()
  }
}

export const sessionStore = new SessionStore()
