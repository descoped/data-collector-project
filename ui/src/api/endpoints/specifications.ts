import { dcFetch } from '../client'
import type {
  DraftRequestBody,
  DraftResponse,
  DryRunRequestBody,
  DryRunResult,
  FormatResponse,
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
 * Optional future endpoint (backend item 5, FR-23).
 * Returns 404 DcApiError when the server does not expose formatting yet.
 */
export async function formatSpecification(
  specificationText: string,
  signal?: AbortSignal,
): Promise<FormatResponse> {
  const res = await dcFetch<FormatResponse | string>({
    method: 'POST',
    path: '/specifications/format',
    body: specificationText,
    contentType: 'text/plain; charset=utf-8',
    signal,
  })
  if (typeof res.data === 'string') {
    return { specification: res.data }
  }
  return res.data
}

/**
 * Optional future endpoint (backend item 5, FR-24).
 * Returns 404 DcApiError when the server does not expose drafting yet.
 */
export async function draftSpecification(
  body: DraftRequestBody,
  signal?: AbortSignal,
): Promise<DraftResponse> {
  const res = await dcFetch<DraftResponse>({
    method: 'POST',
    path: '/specifications/draft',
    body: JSON.stringify(body),
    contentType: 'application/json',
    accept: 'application/json',
    signal,
  })
  return res.data
}
