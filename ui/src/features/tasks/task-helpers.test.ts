import { describe, expect, it } from 'vitest'
import { extractHealthWorkers } from './task-helpers'

describe('extractHealthWorkers', () => {
  it('extracts the members worker-<task-id>, and not worker-history', () => {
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
