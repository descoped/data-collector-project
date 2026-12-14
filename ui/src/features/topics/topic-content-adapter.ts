import { dcFetch } from '@/api/client'
import { DcApiError } from '@/api/types'

/**
 * Adapter boundary for future backend topic-reading endpoints (FR-38, backend item 11).
 *
 * Until the server exposes topic reading over HTTP, a 404 response resolves to
 * `{ status: 'absent' }` so the UI renders an honest absent state without faking data.
 * Once backend item 11 lands, the same adapter renders plain-text positions, manifests,
 * and parts for unencrypted topics, or a fail-closed "Locked" state for encrypted topics.
 */

export interface TopicContentPart {
  key: string
  contentType?: string | null
  size?: number | null
  sha256?: string | null
  text?: string | null
}

export interface TopicContentEntry {
  position: string
  timestamp?: string | null
  manifest?: Record<string, unknown> | null
  parts: TopicContentPart[]
}

export interface TopicContentPage {
  topic: string
  locked: boolean
  entries: TopicContentEntry[]
  nextPosition?: string | null
}

export type TopicContentReadResult =
  | { status: 'absent' }
  | { status: 'ready'; page: TopicContentPage }

export interface TopicContentAdapter {
  readTopic(
    topic: string,
    options?: { from?: string; limit?: number; signal?: AbortSignal },
  ): Promise<TopicContentReadResult>
}

export const httpTopicContentAdapter: TopicContentAdapter = {
  async readTopic(topic, options) {
    try {
      const res = await dcFetch<TopicContentPage>({
        method: 'GET',
        path: `/topics/${encodeURIComponent(topic)}/messages`,
        query: {
          from: options?.from,
          limit: options?.limit,
        },
        accept: 'application/json',
        signal: options?.signal,
      })
      const data = res.data
      if (!data || typeof data !== 'object') {
        return { status: 'absent' }
      }
      return {
        status: 'ready',
        page: {
          topic: typeof data.topic === 'string' ? data.topic : topic,
          locked: Boolean(data.locked),
          entries: Array.isArray(data.entries) ? data.entries : [],
          nextPosition: data.nextPosition ?? null,
        },
      }
    } catch (error) {
      if (error instanceof DcApiError && error.status === 404) {
        return { status: 'absent' }
      }
      throw error
    }
  },
}
