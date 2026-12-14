import { dcFetch } from '../client'
import { isUnreadableTopicEndingInFull, mergeIntegrityCheckRows, normalizeEpochSentinel } from '../server-workarounds'
import type {
  IntegrityCheckFullSummary,
  IntegrityCheckJobStatus,
  IntegrityCheckSummary,
} from '../types'

export async function listIntegrityChecks(signal?: AbortSignal): Promise<IntegrityCheckJobStatus[]> {
  const res = await dcFetch<IntegrityCheckJobStatus[]>({
    method: 'GET',
    path: '/check-integrity',
    accept: 'application/json',
    signal,
  })
  return mergeIntegrityCheckRows(Array.isArray(res.data) ? res.data : [])
}

export async function startIntegrityCheck(topic: string, signal?: AbortSignal): Promise<void> {
  await dcFetch<string>({
    method: 'PUT',
    path: `/check-integrity/${encodeURIComponent(topic)}`,
    signal,
  })
}

export async function getIntegrityCheckSummary(
  topic: string,
  signal?: AbortSignal,
): Promise<IntegrityCheckSummary> {
  if (isUnreadableTopicEndingInFull(topic)) {
    throw new Error("This topic's summary cannot be read")
  }
  const res = await dcFetch<IntegrityCheckSummary>({
    method: 'GET',
    path: `/check-integrity/${encodeURIComponent(topic)}`,
    accept: 'application/json',
    signal,
  })
  return {
    ...res.data,
    ended: normalizeEpochSentinel(res.data.ended),
  }
}

export async function getIntegrityCheckFullSummary(
  topic: string,
  signal?: AbortSignal,
): Promise<IntegrityCheckFullSummary> {
  const res = await dcFetch<IntegrityCheckFullSummary>({
    method: 'GET',
    path: `/check-integrity/${encodeURIComponent(topic)}/full`,
    accept: 'application/json',
    signal,
  })
  return {
    ...res.data,
    ended: normalizeEpochSentinel(res.data.ended),
    duplicates: Array.isArray(res.data.duplicates) ? res.data.duplicates : [],
  }
}

export async function stopIntegrityCheck(topic: string, signal?: AbortSignal): Promise<void> {
  await dcFetch<string>({
    method: 'DELETE',
    path: `/check-integrity/${encodeURIComponent(topic)}`,
    signal,
  })
}
