import { QueryClient, queryOptions } from '@tanstack/react-query'
import {
  getHealth,
  getHealthAlive,
  getHealthReady,
  getHostLimits,
  getIntegrityCheckFullSummary,
  getIntegrityCheckSummary,
  getDraftReaders,
  getStoredSpecification,
  getTopicMessages,
  listStoredSpecifications,
  listTopics,
  getRecoverySummary,
  getTasks,
  listIntegrityChecks,
  listRecoveryIndexes,
  type HealthQueryOptions,
} from './endpoints'
import { DcApiError } from './types'

export const POLL_MS = {
  healthActive: 3_000,
  healthIdle: 5_000,
  limitsActive: 1_000,
  limitsIdle: 5_000,
  integrityActive: 1_000,
  integrityIdle: 10_000,
  topicFollow: 2_000,
} as const

export const queryKeys = {
  health: (options?: HealthQueryOptions) => ['health', options ?? {}] as const,
  healthAlive: () => ['health', 'alive'] as const,
  healthReady: () => ['health', 'ready'] as const,
  tasks: () => ['tasks'] as const,
  limits: () => ['limits'] as const,
  storedSpecifications: () => ['specifications'] as const,
  storedSpecification: (name: string) => ['specifications', name] as const,
  draftReaders: () => ['specifications', 'draft', 'readers'] as const,
  topics: () => ['topics'] as const,
  topicHead: (topic: string) => ['topics', topic, 'head'] as const,
  integrityList: () => ['integrity', 'list'] as const,
  integritySummary: (topic: string) => ['integrity', 'summary', topic] as const,
  integrityFull: (topic: string) => ['integrity', 'full', topic] as const,
  recoveryList: () => ['recovery', 'list'] as const,
  recoverySummary: (topic: string) => ['recovery', 'summary', topic] as const,
} as const

export function createQueryClient(): QueryClient {
  return new QueryClient({
    defaultOptions: {
      queries: {
        retry: (failureCount, error) => {
          if (error instanceof DcApiError) {
            if (
              error.kind === 'unauthorized' ||
              error.kind === 'origin-refused' ||
              error.kind === 'cors' ||
              error.kind === 'not-found' ||
              error.kind === 'bad-request' ||
              error.kind === 'conflict' ||
              error.kind === 'payload-too-large'
            ) {
              return false
            }
          }
          return failureCount < 1
        },
        refetchOnWindowFocus: false,
        refetchIntervalInBackground: false,
        staleTime: 1_000,
      },
    },
  })
}

export function healthQueryOptions(options?: HealthQueryOptions, refetchInterval: number | false = POLL_MS.healthActive) {
  return queryOptions({
    queryKey: queryKeys.health(options),
    queryFn: ({ signal }) => getHealth(options, signal),
    refetchInterval,
  })
}

export function healthAliveQueryOptions(refetchInterval: number | false = POLL_MS.healthActive) {
  return queryOptions({
    queryKey: queryKeys.healthAlive(),
    queryFn: ({ signal }) => getHealthAlive(signal),
    refetchInterval,
  })
}

export function healthReadyQueryOptions(refetchInterval: number | false = POLL_MS.healthActive) {
  return queryOptions({
    queryKey: queryKeys.healthReady(),
    queryFn: ({ signal }) => getHealthReady(signal),
    refetchInterval,
  })
}

export function tasksQueryOptions(refetchInterval: number | false = POLL_MS.healthActive) {
  return queryOptions({
    queryKey: queryKeys.tasks(),
    queryFn: ({ signal }) => getTasks(signal),
    refetchInterval,
  })
}

export function limitsQueryOptions(refetchInterval: number | false = POLL_MS.limitsIdle) {
  return queryOptions({
    queryKey: queryKeys.limits(),
    queryFn: ({ signal }) => getHostLimits(signal),
    refetchInterval,
  })
}

export function storedSpecificationsQueryOptions() {
  return queryOptions({
    queryKey: queryKeys.storedSpecifications(),
    queryFn: ({ signal }) => listStoredSpecifications(signal),
  })
}

export function storedSpecificationQueryOptions(name: string) {
  return queryOptions({
    queryKey: queryKeys.storedSpecification(name),
    queryFn: ({ signal }) => getStoredSpecification(name, signal),
  })
}

export function draftReadersQueryOptions() {
  return queryOptions({
    queryKey: queryKeys.draftReaders(),
    queryFn: ({ signal }) => getDraftReaders(signal),
    staleTime: 60_000,
  })
}

export function topicsQueryOptions(refetchInterval: number | false = POLL_MS.healthIdle) {
  return queryOptions({
    queryKey: queryKeys.topics(),
    queryFn: ({ signal }) => listTopics(signal),
    refetchInterval,
  })
}

/** The end of a topic: its last message, and whether its content is encrypted. */
export function topicHeadQueryOptions(topic: string, refetchInterval: number | false = false) {
  return queryOptions({
    queryKey: queryKeys.topicHead(topic),
    queryFn: ({ signal }) => getTopicMessages(topic, { limit: 1 }, signal),
    refetchInterval,
  })
}

export function integrityListQueryOptions(refetchInterval: number | false = POLL_MS.integrityIdle) {
  return queryOptions({
    queryKey: queryKeys.integrityList(),
    queryFn: ({ signal }) => listIntegrityChecks(signal),
    refetchInterval,
  })
}

export function integritySummaryQueryOptions(topic: string, refetchInterval: number | false = POLL_MS.integrityActive) {
  return queryOptions({
    queryKey: queryKeys.integritySummary(topic),
    queryFn: ({ signal }) => getIntegrityCheckSummary(topic, signal),
    refetchInterval,
  })
}

export function integrityFullQueryOptions(topic: string, enabled: boolean) {
  return queryOptions({
    queryKey: queryKeys.integrityFull(topic),
    queryFn: ({ signal }) => getIntegrityCheckFullSummary(topic, signal),
    enabled,
  })
}

export function recoveryListQueryOptions(refetchInterval: number | false = POLL_MS.integrityIdle) {
  return queryOptions({
    queryKey: queryKeys.recoveryList(),
    queryFn: ({ signal }) => listRecoveryIndexes(signal),
    refetchInterval,
  })
}

export function recoverySummaryQueryOptions(topic: string, refetchInterval: number | false = POLL_MS.integrityActive) {
  return queryOptions({
    queryKey: queryKeys.recoverySummary(topic),
    queryFn: ({ signal }) => getRecoverySummary(topic, signal),
    refetchInterval,
  })
}
