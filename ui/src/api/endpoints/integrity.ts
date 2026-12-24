import { dcFetch } from '../client'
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
  return Array.isArray(res.data) ? res.data : []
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
  const res = await dcFetch<IntegrityCheckSummary>({
    method: 'GET',
    path: `/check-integrity/${encodeURIComponent(topic)}`,
    accept: 'application/json',
    signal,
  })
  return res.data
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
