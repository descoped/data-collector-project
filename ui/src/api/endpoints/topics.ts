import { dcFetch } from '../client'
import type { TopicMessagesPage } from '../types'

/** The topics the server knows. */
export async function listTopics(signal?: AbortSignal): Promise<string[]> {
  const res = await dcFetch<{ topics: Array<{ name: string }> }>({
    path: '/topics',
    accept: 'application/json',
    signal,
  })
  return (res.data.topics ?? []).map((topic) => topic.name)
}

export interface TopicMessagesOptions {
  /** Read the messages after this one. */
  after?: string
  /** Or the messages from this time on, an ISO-8601 instant. */
  since?: string
  limit?: number
}

/** A page of a topic's messages, in the order of the stream. */
export async function getTopicMessages(
  topic: string,
  options: TopicMessagesOptions = {},
  signal?: AbortSignal,
): Promise<TopicMessagesPage> {
  const res = await dcFetch<TopicMessagesPage>({
    path: `/topics/${encodeURIComponent(topic)}/messages`,
    query: { after: options.after, since: options.since, limit: options.limit },
    accept: 'application/json',
    signal,
  })
  return res.data
}

/** The bytes of one content of a message, at most `bytes` of them. The server never gives them a type that runs. */
export async function getTopicContent(
  topic: string,
  messageId: string,
  key: string,
  bytes?: number,
  signal?: AbortSignal,
): Promise<Uint8Array> {
  const res = await dcFetch({
    path: `/topics/${encodeURIComponent(topic)}/messages/${encodeURIComponent(messageId)}/content/${encodeURIComponent(key)}`,
    query: { bytes },
    binary: true,
    signal,
  })
  return res.bytes ?? new Uint8Array()
}
