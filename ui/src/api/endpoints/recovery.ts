import { dcFetch } from '../client'
import type { RecoverySummary } from '../types'

export async function listRecoveryIndexes(signal?: AbortSignal): Promise<string[]> {
  const res = await dcFetch<string[]>({
    method: 'GET',
    path: '/recovery',
    accept: 'application/json',
    signal,
  })
  return Array.isArray(res.data) ? res.data : []
}

export async function getRecoverySummary(topic: string, signal?: AbortSignal): Promise<RecoverySummary> {
  const res = await dcFetch<RecoverySummary>({
    method: 'GET',
    path: `/recovery/${encodeURIComponent(topic)}`,
    accept: 'application/json',
    signal,
  })
  return res.data
}

export async function startRecovery(sourceTopic: string, targetTopic: string, signal?: AbortSignal): Promise<void> {
  await dcFetch<string>({
    method: 'PUT',
    path: `/recovery/${encodeURIComponent(sourceTopic)}`,
    query: { toTopic: targetTopic },
    signal,
  })
}

export async function stopRecovery(topic: string, signal?: AbortSignal): Promise<void> {
  await dcFetch<string>({
    method: 'DELETE',
    path: `/recovery/${encodeURIComponent(topic)}`,
    signal,
  })
}
