import { dcFetch } from '../client'
import { assertValidTaskUuid } from '../server-workarounds'
import type { RunningTask, StartTaskResult, TaskSettingsParams } from '../types'

export async function getTasks(signal?: AbortSignal): Promise<RunningTask[]> {
  const res = await dcFetch<RunningTask[]>({
    method: 'GET',
    path: '/tasks',
    accept: 'application/json',
    signal,
  })
  return Array.isArray(res.data) ? res.data : []
}

export async function startTask(
  specificationText: string,
  settings?: TaskSettingsParams,
  signal?: AbortSignal,
): Promise<StartTaskResult> {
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

  const res = await dcFetch<Record<string, unknown> | string>({
    method: 'PUT',
    path: '/tasks',
    query,
    body: specificationText,
    contentType: 'text/plain; charset=utf-8',
    signal,
  })

  // Backend item 1 forward compatibility: read task-id from Location or JSON body if present.
  const location = res.headers.get('location')
  let taskId: string | null = null
  if (res.data && typeof res.data === 'object' && typeof res.data['task-id'] === 'string') {
    taskId = res.data['task-id']
  } else if (location) {
    const segments = location.split('/').filter(Boolean)
    taskId = segments[segments.length - 1] ?? null
  }

  return {
    status: 201,
    taskId,
    location,
  }
}

export async function stopTask(taskId: string, signal?: AbortSignal): Promise<void> {
  const validId = assertValidTaskUuid(taskId)
  await dcFetch<string>({
    method: 'DELETE',
    path: `/tasks/${encodeURIComponent(validId)}`,
    signal,
  })
}
