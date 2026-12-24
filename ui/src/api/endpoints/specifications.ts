import { dcFetch } from '../client'
import type {
  DraftReader,
  DraftResponse,
  DryRunRequestBody,
  DryRunResult,
  FormatResponse,
  OutlineResponse,
  ProbeResult,
  StoredSpecification,
  StoredSpecificationText,
  TaskSettingsParams,
  ValidateResponse,
} from '../types'

export async function validateSpecification(
  specificationText: string,
  settings?: TaskSettingsParams,
  signal?: AbortSignal,
): Promise<ValidateResponse> {
  const query: Record<string, string | number | boolean | undefined> = {}
  if (settings?.limit !== undefined) query.limit = settings.limit
  if (settings?.['read-ahead'] !== undefined) query['read-ahead'] = settings['read-ahead']
  if (settings?.debug !== undefined) query.debug = settings.debug
  if (settings?.previous) query.previous = settings.previous
  if (settings?.parameters) {
    for (const [key, value] of Object.entries(settings.parameters)) {
      if (value !== '') {
        query[key] = value
      }
    }
  }

  const res = await dcFetch<ValidateResponse>({
    method: 'POST',
    path: '/specifications/validate',
    query,
    body: specificationText,
    contentType: 'text/plain; charset=utf-8',
    accept: 'application/json',
    signal,
  })
  return res.data
}

export async function dryRunSpecification(
  functionId: string,
  body: DryRunRequestBody,
  signal?: AbortSignal,
): Promise<DryRunResult> {
  const res = await dcFetch<DryRunResult>({
    method: 'POST',
    path: '/specifications/dry-run',
    query: { function: functionId },
    body: JSON.stringify(body),
    contentType: 'application/json',
    accept: 'application/json',
    signal,
  })
  return res.data
}

/**
 * Sends the one request a function starts with to the source, for real, and gives back its answer. Nothing is stored
 * and no step of the function runs: the answer is a sample to build the rest of the text on.
 */
export async function probeSpecification(
  functionId: string,
  body: Omit<DryRunRequestBody, 'response'>,
  signal?: AbortSignal,
): Promise<ProbeResult> {
  // parameters and arguments are optional: left out, the text's own defaults and a feed's start apply
  const res = await dcFetch<ProbeResult>({
    method: 'POST',
    path: '/specifications/probe',
    query: { function: functionId },
    body: JSON.stringify(body),
    contentType: 'application/json',
    accept: 'application/json',
    signal,
  })
  return res.data
}

/** The text in the formatter's layout, or null with the diagnostics when it does not read. */
export async function formatSpecification(
  specificationText: string,
  signal?: AbortSignal,
): Promise<FormatResponse> {
  const res = await dcFetch<FormatResponse>({
    method: 'POST',
    path: '/specifications/format',
    body: specificationText,
    contentType: 'text/plain; charset=utf-8',
    accept: 'application/json',
    signal,
  })
  return res.data
}

/** What a specification declares, read by the server: also of a text that is still being written. */
export async function outlineSpecification(specificationText: string, signal?: AbortSignal): Promise<OutlineResponse> {
  const res = await dcFetch<OutlineResponse>({
    method: 'POST',
    path: '/specifications/outline',
    body: specificationText,
    contentType: 'text/plain; charset=utf-8',
    accept: 'application/json',
    signal,
  })
  return res.data
}

/** The API document readers the server has. */
export async function getDraftReaders(signal?: AbortSignal): Promise<DraftReader[]> {
  const res = await dcFetch<{ readers: DraftReader[] }>({
    path: '/specifications/draft',
    accept: 'application/json',
    signal,
  })
  return res.data.readers ?? []
}

export interface DraftOptions {
  reader?: string
  service?: string
  resources?: string[]
  id?: string
  topic?: string
}

/** Lists the resources of an API document, or drafts a specification of the resources named. Nothing is fetched. */
export async function draftSpecification(
  document: string,
  options: DraftOptions = {},
  signal?: AbortSignal,
): Promise<DraftResponse> {
  const res = await dcFetch<DraftResponse>({
    method: 'POST',
    path: '/specifications/draft',
    query: {
      reader: options.reader,
      service: options.service,
      resource: options.resources,
      id: options.id,
      topic: options.topic,
    },
    body: document,
    contentType: 'application/octet-stream',
    accept: 'application/json',
    signal,
  })
  return res.data
}

/** An entity tag without its quotes: the server writes it quoted, in a header and in an entry alike. */
function unquote(etag: string | null | undefined): string {
  return (etag ?? '').replace(/^W\//, '').replace(/^"|"$/g, '')
}

function entry(stored: StoredSpecification): StoredSpecification {
  return { ...stored, etag: unquote(stored.etag) }
}

export async function listStoredSpecifications(signal?: AbortSignal): Promise<StoredSpecification[]> {
  const res = await dcFetch<{ specifications: StoredSpecification[] }>({
    path: '/specifications',
    accept: 'application/json',
    signal,
  })
  return (res.data.specifications ?? []).map(entry)
}

export async function getStoredSpecification(name: string, signal?: AbortSignal): Promise<StoredSpecificationText> {
  const res = await dcFetch<string>({
    path: `/specifications/${encodeURIComponent(name)}`,
    accept: 'text/plain',
    signal,
  })
  return {
    name,
    text: res.text,
    bytes: new TextEncoder().encode(res.text).length,
    modified: res.headers.get('last-modified') ?? '',
    etag: unquote(res.headers.get('etag')),
  }
}

/**
 * What must hold of the name for a text to be stored under it, checked by the server in one step with the write: it
 * still holds the text opened at an etag, it is new, or nothing (the text there is replaced).
 */
export type StorePrecondition = { etag: string } | 'new' | 'none'

/** Stores the text under the name. A precondition that does not hold is refused (412, the error kind `changed`). */
export async function putStoredSpecification(
  name: string,
  text: string,
  precondition: StorePrecondition,
  signal?: AbortSignal,
): Promise<StoredSpecification> {
  const res = await dcFetch<StoredSpecification>({
    method: 'PUT',
    path: `/specifications/${encodeURIComponent(name)}`,
    body: text,
    contentType: 'text/plain; charset=utf-8',
    accept: 'application/json',
    headers:
      precondition === 'none'
        ? undefined
        : precondition === 'new'
          ? { 'If-None-Match': '*' }
          : { 'If-Match': `"${unquote(precondition.etag)}"` },
    signal,
  })
  return entry(res.data)
}

export async function deleteStoredSpecification(name: string, signal?: AbortSignal): Promise<void> {
  await dcFetch({ method: 'DELETE', path: `/specifications/${encodeURIComponent(name)}`, signal })
}
