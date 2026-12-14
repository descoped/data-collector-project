import { dcFetch } from '../client'
import type { LanguageFeatureDocument, LanguageListResponse } from '../types'

export async function getLanguageFeatures(signal?: AbortSignal): Promise<LanguageListResponse> {
  const res = await dcFetch<LanguageListResponse>({
    method: 'GET',
    path: '/language',
    accept: 'application/json',
    signal,
  })
  return res.data
}

export async function getLanguageFeatureDocument(
  feature: string,
  version: string,
  signal?: AbortSignal,
): Promise<LanguageFeatureDocument> {
  const res = await dcFetch<LanguageFeatureDocument>({
    method: 'GET',
    path: `/language/${encodeURIComponent(feature)}/${encodeURIComponent(version)}`,
    accept: 'application/json',
    signal,
  })
  return res.data
}
