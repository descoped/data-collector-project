import { dcFetch } from '../client'
import type { HostLimitStatus, LimitsListResponse } from '../types'

export async function getHostLimits(signal?: AbortSignal): Promise<HostLimitStatus[]> {
  const res = await dcFetch<LimitsListResponse>({
    method: 'GET',
    path: '/limits',
    accept: 'application/json',
    signal,
  })
  return Array.isArray(res.data?.hosts) ? res.data.hosts : []
}

export async function getHostLimit(host: string, signal?: AbortSignal): Promise<HostLimitStatus> {
  const res = await dcFetch<HostLimitStatus>({
    method: 'GET',
    path: `/limits/${encodeURIComponent(host)}`,
    accept: 'application/json',
    signal,
  })
  return res.data
}

export async function clearHostBlock(host: string, signal?: AbortSignal): Promise<HostLimitStatus> {
  const res = await dcFetch<HostLimitStatus>({
    method: 'DELETE',
    path: `/limits/${encodeURIComponent(host)}`,
    accept: 'application/json',
    signal,
  })
  return res.data
}
