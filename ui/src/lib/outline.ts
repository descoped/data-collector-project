import * as React from 'react'
import { outlineSpecification } from '@/api/endpoints'
import type { OutlineResponse, OutlineValue } from '@/api/types'

/**
 * What the text of a specification declares, as the server reads it (`POST /specifications/outline`). The UI has no
 * reader of the language of its own: a text is outlined once, and kept while it is one of the latest texts.
 */

export interface OutlineParameter {
  name: string
  type: NonNullable<OutlineValue['type']>
  /** The default a form starts from; empty when it is a setting, a secret or a call, which only the server reads. */
  defaultValue: string
  /** The default as the text has it. */
  written: string
  line: number
}

export type FunctionKind = 'get' | 'post' | 'put' | 'delete' | 'feed' | 'crawl' | 'journey' | 'connector'

export interface OutlineFunction {
  id: string
  kind: FunctionKind
  params: string[]
  line: number
  hasProcessStep: boolean
  /** True when a feed fetches its first paging value with a request of its own. */
  hasRequestStart: boolean
  startPagingVar: string | null
  startPagingDefault: string | null
}

export interface SpecificationOutline {
  specificationId: string | null
  title: string | null
  topic: string | null
  uses: Array<{ feature: string; version: string }>
  parameters: OutlineParameter[]
  functions: OutlineFunction[]
  hasFeed: boolean
  hasCarry: boolean
  hasBulk: boolean
  hasCrawl: boolean
  hasJourney: boolean
  hasConnector: boolean
  hasProcessStep: boolean
}

function literal(value: OutlineValue): string | null {
  const plain = value.type === 'string' || value.type === 'integer' || value.type === 'boolean'
  return plain && value.default !== null ? String(value.default) : null
}

export function outlineOf(answer: OutlineResponse): SpecificationOutline {
  const kinds = new Set(answer.functions.map((fn) => fn.kind))
  return {
    specificationId: answer.id,
    title: answer.name,
    topic: answer.topic,
    uses: answer.uses,
    parameters: answer.parameters.map((parameter) => ({
      name: parameter.name,
      type: parameter.type ?? 'string',
      defaultValue: literal(parameter) ?? '',
      written: String(parameter.default ?? ''),
      line: parameter.line,
    })),
    functions: answer.functions.map((fn) => ({
      id: fn.id,
      kind: fn.kind,
      params: fn.parameters,
      line: fn.line,
      hasProcessStep: fn.process,
      hasRequestStart: fn.paging?.type === 'request',
      startPagingVar: fn.paging?.name ?? null,
      startPagingDefault: fn.paging ? literal(fn.paging) : null,
    })),
    hasFeed: kinds.has('feed'),
    hasCarry: answer.functions.some((fn) => fn.carries),
    hasBulk: answer.functions.some((fn) => fn['items-file']),
    hasCrawl: kinds.has('crawl'),
    hasJourney: kinds.has('journey'),
    hasConnector: kinds.has('connector'),
    hasProcessStep: answer.functions.some((fn) => fn.process),
  }
}

const EMPTY: SpecificationOutline = outlineOf({
  complete: false,
  id: null,
  name: null,
  topic: null,
  uses: [],
  parameters: [],
  functions: [],
})

const MOST_KEPT = 20
const DEBOUNCE_MS = 200

const kept = new Map<string, SpecificationOutline>()
const listeners = new Set<() => void>()

function subscribe(listener: () => void): () => void {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

function known(text: string): SpecificationOutline | null {
  return text.trim() === '' ? EMPTY : (kept.get(text) ?? null)
}

/** The outline of a text. Rejects as any request to the server does. */
export async function readOutline(text: string): Promise<SpecificationOutline> {
  const before = known(text)
  if (before) return before
  const outline = outlineOf(await outlineSpecification(text))
  kept.set(text, outline)
  if (kept.size > MOST_KEPT) kept.delete(kept.keys().next().value!)
  listeners.forEach((listener) => listener())
  return outline
}

/** The outline of a text, or an empty one when the server cannot be asked: for a report that does not depend on it. */
export function outlineIfRead(text: string): Promise<SpecificationOutline> {
  return readOutline(text).catch(() => EMPTY)
}

/** The outline of exactly this text, or `null` until the server has read it. */
export function useOutlineOf(text: string): SpecificationOutline | null {
  const outline = React.useSyncExternalStore(subscribe, () => known(text))
  React.useEffect(() => {
    if (outline) return
    // a text that is being written is read once the writing pauses; when it cannot be read, the last outline stays
    const timer = window.setTimeout(() => void readOutline(text).catch(() => undefined), DEBOUNCE_MS)
    return () => window.clearTimeout(timer)
  }, [text, outline])
  return outline
}

/** The outline of a text that changes: the one before it until the server has read the new one. */
export function useOutline(text: string): SpecificationOutline {
  const outline = useOutlineOf(text)
  const [last, setLast] = React.useState<SpecificationOutline>(EMPTY)
  if (outline && outline !== last) setLast(outline)
  return outline ?? last
}

/**
 * Computes client-side dry-run refusal reasons so the Run button can
 * explain why a function cannot be dry-run before calling the server.
 */
export function getDryRunRefusalReason(
  parsed: SpecificationOutline,
  functionId: string | null,
  providedArguments: Record<string, string | number | boolean | null | undefined> = {},
): string | null {
  if (!functionId) {
    if (parsed.functions.length === 0) {
      return 'Add a request function, feed or crawl to run a dry run.'
    }
    return 'Choose a function for the dry run.'
  }

  const fn = parsed.functions.find((f) => f.id === functionId)
  if (!fn) {
    return null
  }

  if (fn.kind === 'journey') {
    return 'A dry run does not support a journey'
  }
  if (fn.kind === 'connector') {
    return 'A dry run does not support a connector'
  }
  if (fn.hasProcessStep) {
    return 'A dry run does not support a function with a process step'
  }
  if (fn.kind === 'feed' && fn.hasRequestStart && fn.startPagingVar) {
    const val = providedArguments[fn.startPagingVar]
    if (val === undefined || val === null || String(val).trim() === '') {
      return 'Enter the paging value'
    }
  }

  return null
}
