import { dcFetch } from '../client'

export async function getMetricsText(names?: string[], signal?: AbortSignal): Promise<string> {
  const res = await dcFetch<string>({
    method: 'GET',
    path: '/metrics',
    query: names && names.length > 0 ? { 'name[]': names } : undefined,
    accept: 'text/plain',
    signal,
  })
  return res.text
}
