import { dcFetch } from '../client'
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

  const res = await dcFetch<string>({
    method: 'PUT',
    path: '/tasks',
    query,
    body: specificationText,
    contentType: 'text/plain; charset=utf-8',
    signal,
  })

  // the Location of the started task: /tasks/<task-id>
  const taskId = res.headers.get('location')?.split('/').at(-1)
  if (!taskId) {
    throw new Error('The server started the task, and its response has no Location with the task id.')
  }
  return { taskId }
}

export async function stopTask(taskId: string, signal?: AbortSignal): Promise<void> {
  await dcFetch<string>({
    method: 'DELETE',
    path: `/tasks/${encodeURIComponent(taskId)}`,
    signal,
  })
}
