import { describe, expect, it } from 'vitest'
import { TurnRecord } from '../src/agent/turn-record.js'
import type { DcDiagnostic } from '../src/dc/client.js'
import { analyzeSample } from '../src/knowledge/sample-analyzer.js'

describe('analyzeSample', () => {
  it('gives the lists, their keys and times, and what leads to the next page, and no value', () => {
    const page = {
      data: [
        { id: 'secret-a', state: 'open', changed: '2026-01-02T10:00:00Z', who: { 'e-mail': 'a@example.com' }, tags: ['x'] },
        { id: 'secret-b', state: 'open', changed: '2026-01-03T10:00:00Z', who: { 'e-mail': 'b@example.com' }, tags: [] },
      ],
      paging: { next_cursor: 'c-secret', total: 7 },
      links: { next: 'https://api.example.com/items?cursor=c-secret' },
      motd: 'hello',
    }
    const analysis = analyzeSample(JSON.stringify(page))
    expect(analysis).toEqual({
      format: 'json',
      lists: [
        {
          items: '.data[]',
          entries: 2,
          fields: [
            { query: '.id', type: 'string' },
            { query: '.state', type: 'string' },
            { query: '.changed', type: 'string (date and time)' },
            { query: '.who["e-mail"]', type: 'string' },
            { query: '.tags', type: 'array' },
          ],
          keys: ['.id', '.changed', '.who["e-mail"]'],
          times: ['.changed'],
        },
        { items: '.data[].tags[]', entries: 1, fields: [{ query: '.', type: 'string' }], keys: ['.'], times: [] },
      ],
      paging: [
        { query: '.paging.next_cursor', type: 'string' },
        { query: '.paging.total', type: 'integer' },
        { query: '.links.next', type: 'string (URL)' },
      ],
    })
    expect(JSON.stringify(analysis)).not.toMatch(/secret|example|hello/)
  })

  it('reads a list at the root, a field only some entries have, and one document in each line', () => {
    const lines = '{"n":1,"at":null}\n{"n":2,"at":"2026-01-02"}\n{"n":2}\n'
    expect(analyzeSample(lines)).toMatchObject({
      format: 'ndjson',
      lists: [
        {
          items: '.[]',
          entries: 3,
          fields: [
            { query: '.n', type: 'integer' },
            { query: '.at', type: 'null or string (date)', presentIn: 2 },
          ],
          keys: [],
          times: ['.at'],
        },
      ],
      paging: [],
    })
  })

  it('gives an object whose names are data as a list of its values, without the names', () => {
    const accounts = Object.fromEntries(
      ['anna', 'bert', 'carl', 'dora', 'emil', 'fred'].map((name) => [name, { open: 1, orders: [{ no: 1 }] }]),
    )
    const analysis = analyzeSample(
      JSON.stringify({
        customers: { 'ann@example.com': { since: '2026-01-02' }, 'bob@example.com': { since: '2026-01-03' } },
        accounts,
        list: [{ id: 'x', rates: { '2026-01-02': 1.5 } }],
        links: Object.fromEntries(['self', 'next', 'a', 'b', 'c', 'd'].map((name) => [name, { href: 'https://x' }])),
      }),
    )
    expect(analysis?.lists.map((list) => [list.items, list.entries])).toEqual(
      expect.arrayContaining([
        ['.customers[]', 2],
        ['.accounts[]', 6],
        ['.accounts[].orders[]', 1],
        ['.list[]', 1],
        ['.list[].rates[]', 1],
      ]),
    )
    expect(analysis?.lists.find((list) => list.items === '.list[]')?.fields).toEqual([
      { query: '.id', type: 'string' },
      { query: '.rates', type: 'object (its names are data)' },
    ])
    expect(analysis?.paging).toContainEqual({ query: '.links.next.href', type: 'string (URL)' })
    expect(JSON.stringify(analysis)).not.toMatch(/example|anna|fred|2026/)
  })

  it('has nothing to say of a text that is not JSON, such as one that was cut off', () => {
    expect(analyzeSample('{"data": [{"id": 1}, {"i')).toBeNull()
    expect(analyzeSample('<html></html>')).toBeNull()
  })

  it('bounds what it gives and says so', () => {
    const wide = Object.fromEntries(Array.from({ length: 100 }, (_, i) => [`f${i}`, i]))
    const analysis = analyzeSample(JSON.stringify([wide]))
    expect(analysis?.lists[0]?.fields).toHaveLength(40)
    expect(analysis?.omitted).toBeDefined()
    const deep = `${'{"a":'.repeat(3000)}1${'}'.repeat(3000)}`
    expect(analyzeSample(deep)?.omitted).toBeDefined()
  })
})

describe('TurnRecord', () => {
  const error = (code: string, line: number): DcDiagnostic =>
    ({ severity: 'ERROR', code, message: `${code} is wrong`, line, column: 1 }) as unknown as DcDiagnostic

  it('gives what was tried of exactly the text that is proposed, the last try of each function', () => {
    const turn = new TurnRecord()
    turn.noteTried('text one\n', { functionName: 'list', items: 0, next: null, problem: null })
    turn.noteTried('text one', { functionName: 'list', items: 3, next: '"c2"', problem: null })
    expect(turn.triedOf('text one')).toEqual([{ functionName: 'list', items: 3, next: '"c2"', problem: null }])
    expect(turn.triedOf('text two')).toEqual([])
  })

  it('warns when the same error comes back a third time, wherever it is, and stops at the fourth', () => {
    const turn = new TurnRecord()
    expect(turn.noteCheck([error('spec.x', 1)])).toBeUndefined()
    expect(turn.noteCheck([error('spec.x', 4), error('spec.y', 1)])).toBeUndefined()
    expect(turn.noteCheck([error('spec.x', 2)])).toContain('came back in 3 checks')
    expect(turn.stuck).toBe(false)
    expect(turn.noteCheck([error('spec.x', 2)])).toContain('No tool runs any more')
    expect(turn.stuck).toBe(true)
  })

  it('starts over once a check does not have the error', () => {
    const turn = new TurnRecord()
    for (const code of ['spec.x', 'spec.x', 'spec.y', 'spec.x', 'spec.x']) {
      expect(turn.noteCheck([error(code, 1)])).toBeUndefined()
    }
    expect(turn.stuck).toBe(false)
  })
})
