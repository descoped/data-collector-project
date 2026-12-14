import { describe, expect, it } from 'vitest'
import {
  assertValidTaskUuid,
  canFetchFullDuplicates,
  extractHealthWorkers,
  findStartedTask,
  isUnreadableTopicEndingInFull,
  isValidTaskUuid,
  mergeIntegrityCheckRows,
  normalizeEpochSentinel,
} from './server-workarounds'

describe('server-workarounds', () => {
  describe('UUID guard before DELETE /tasks/{id}', () => {
    it('accepts valid UUIDv4 and UUIDv7 task ids', () => {
      expect(isValidTaskUuid('01a26f74-2408-7b03-bb83-a9144b4cb755')).toBe(true)
      expect(assertValidTaskUuid('01a26f74-2408-7b03-bb83-a9144b4cb755')).toBe('01a26f74-2408-7b03-bb83-a9144b4cb755')
    })

    it('rejects non-UUID ids before calling the server', () => {
      expect(isValidTaskUuid('abc')).toBe(false)
      expect(isValidTaskUuid('')).toBe(false)
      expect(() => assertValidTaskUuid('abc')).toThrow(/not a valid UUID/)
    })
  })

  describe('mergeIntegrityCheckRows', () => {
    it('deduplicates doubled running rows preferring RUNNING over CLOSED/FAILED', () => {
      const merged = mergeIntegrityCheckRows([
        { topic: 'acme-orders', status: 'CLOSED' },
        { topic: 'acme-orders', status: 'RUNNING' },
        { topic: 'acme-reports', status: 'CLOSED' },
      ])
      expect(merged).toEqual([
        { topic: 'acme-orders', status: 'RUNNING' },
        { topic: 'acme-reports', status: 'CLOSED' },
      ])
    })
  })

  describe('normalizeEpochSentinel', () => {
    it('turns 1970-01-01T00:00:00Z into null and preserves real timestamps', () => {
      expect(normalizeEpochSentinel('1970-01-01T00:00:00Z')).toBeNull()
      expect(normalizeEpochSentinel('1970-01-01T00:00:00.000Z')).toBeNull()
      expect(normalizeEpochSentinel(null)).toBeNull()
      expect(normalizeEpochSentinel(undefined)).toBeNull()
      expect(normalizeEpochSentinel('2026-12-13T12:51:15.063Z')).toBe('2026-12-13T12:51:15.063Z')
    })
  })

  describe('topic ending in full & running /full guard', () => {
    it('detects topics ending in full', () => {
      expect(isUnreadableTopicEndingInFull('carefull')).toBe(true)
      expect(isUnreadableTopicEndingInFull('orders-full')).toBe(true)
      expect(isUnreadableTopicEndingInFull('acme-orders')).toBe(false)
    })

    it('blocks /full fetch while RUNNING and allows once CLOSED or FAILED', () => {
      expect(canFetchFullDuplicates({ status: 'RUNNING' })).toBe(false)
      expect(canFetchFullDuplicates({ status: 'CLOSED' })).toBe(true)
      expect(canFetchFullDuplicates({ status: 'FAILED' })).toBe(true)
      expect(canFetchFullDuplicates(null)).toBe(false)
    })
  })

  describe('findStartedTask', () => {
    it('finds a newly running task not in beforeIds', () => {
      const found = findStartedTask({
        beforeIds: new Set(['existing-1']),
        specId: 'AcmeOrdersFrom',
        startedAfterMs: Date.parse('2026-12-14T00:00:00Z'),
        tasks: [
          { 'task-id': 'existing-1', 'specification-id': 'Other', description: 'Old' },
          { 'task-id': 'new-2', 'specification-id': 'AcmeOrdersFrom', description: 'Slow' },
        ],
        history: [],
      })
      expect(found).toEqual({
        location: 'running',
        taskId: 'new-2',
        specificationId: 'AcmeOrdersFrom',
        description: 'Slow',
      })
    })

    it('finds a fast-completing or immediately failed task from worker-history', () => {
      const found = findStartedTask({
        beforeIds: new Set(),
        specId: 'AcmeOrders',
        startedAfterMs: Date.parse('2026-12-14T00:00:10Z'),
        tasks: [],
        history: [
          {
            status: 'COMPLETED',
            'worker-id': 'fast-1',
            specificationId: 'AcmeOrders',
            name: 'Collect the orders',
            started: '2026-12-14T00:00:10.100Z',
            ended: '2026-12-14T00:00:10.300Z',
          },
        ],
      })
      expect(found?.location).toBe('history')
      if (found?.location === 'history') {
        expect(found.worker.status).toBe('COMPLETED')
      }
    })

    it('returns null when nothing new appeared yet', () => {
      const found = findStartedTask({
        beforeIds: new Set(['old-1']),
        specId: 'AcmeOrders',
        startedAfterMs: Date.parse('2026-12-14T00:10:00Z'),
        tasks: [{ 'task-id': 'old-1', 'specification-id': 'AcmeOrders', description: 'Old' }],
        history: [
          {
            status: 'COMPLETED',
            'worker-id': 'older-0',
            specificationId: 'AcmeOrders',
            name: 'Old',
            started: '2026-12-14T00:01:00Z',
          },
        ],
      })
      expect(found).toBeNull()
    })
  })

  describe('extractHealthWorkers', () => {
    it('extracts dynamic worker-<uuid> keys without worker-history', () => {
      const workers = extractHealthWorkers({
        status: 'UP',
        'worker-01a26f74-2408-7b03-bb83-a9144b4cb755': {
          status: 'RUNNING',
          'worker-id': '01a26f74-2408-7b03-bb83-a9144b4cb755',
          specificationId: 'AcmeOrdersFrom',
          name: 'Slow',
        },
        'worker-history': [],
      })
      expect(Object.keys(workers)).toEqual(['01a26f74-2408-7b03-bb83-a9144b4cb755'])
    })
  })
})
