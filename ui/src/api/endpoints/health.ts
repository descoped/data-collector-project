import { dcFetch } from '../client'
import type { HealthReport, ProbeStatus } from '../types'

export interface HealthQueryOptions {
  config?: boolean
  contexts?: boolean
  runtime?: boolean
  threads?: boolean
  all?: boolean
}

export async function getHealth(options?: HealthQueryOptions, signal?: AbortSignal): Promise<HealthReport> {
  const query: Record<string, string | undefined> = {}
  if (options?.all) {
    query.all = 'true'
  } else {
    if (options?.config) query.config = 'true'
    if (options?.contexts) query.contexts = 'true'
    if (options?.runtime) query.runtime = 'true'
    if (options?.threads) query.threads = 'true'
  }
  const res = await dcFetch<HealthReport>({
    method: 'GET',
    path: '/health',
    query,
    accept: 'application/json',
    signal,
  })
  return res.data
}

export async function probeConnection(
  origin: string,
  token: string | null,
  signal?: AbortSignal,
  devNoAuth = false,
): Promise<HealthReport> {
  const res = await dcFetch<HealthReport>({
    method: 'GET',
    path: '/health',
    accept: 'application/json',
    overrideAuth: { origin, token, devNoAuth },
    signal,
  })
  return res.data
}

export async function getHealthAlive(signal?: AbortSignal): Promise<ProbeStatus> {
  const res = await dcFetch<string>({
    method: 'GET',
    path: '/health/alive',
    allowStatuses: [503],
    signal,
  })
  return { ok: res.status === 200, statusCode: res.status }
}

export async function getHealthReady(signal?: AbortSignal): Promise<ProbeStatus> {
  const res = await dcFetch<string>({
    method: 'GET',
    path: '/health/ready',
    allowStatuses: [503],
    signal,
  })
  return { ok: res.status === 200, statusCode: res.status }
}

export async function pingServer(signal?: AbortSignal): Promise<boolean> {
  const res = await dcFetch<string>({
    method: 'GET',
    path: '/ping',
    signal,
  })
  return res.status === 200
}
