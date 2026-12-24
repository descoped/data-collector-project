import { act, renderHook, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { tokenStore } from '@/auth/token-store'
import { json, outlineAnswer, PAGED, serve } from '@/test-support'
import { getDryRunRefusalReason, outlineOf, readOutline, useOutline } from './outline'

describe('the outline of a specification', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    tokenStore.resetForTests('http://127.0.0.1:9995')
    tokenStore.setCredentials('http://127.0.0.1:9995', 'test-token', false)
  })

  it('starts a form from a default only when it is a plain value, and shows the others as written', () => {
    const { parameters } = outlineOf(
      outlineAnswer({
        parameters: [
          { name: 'first', type: 'integer', default: 1 },
          { name: 'all', type: 'boolean', default: false },
          { name: 'token', type: 'secret', default: "secret 'acme.token'" },
          { name: 'region', type: 'setting', default: "setting 'region'" },
        ],
      }),
    )
    expect(parameters.map(({ name, defaultValue, written }) => [name, defaultValue, written])).toEqual([
      ['first', '1', '1'],
      ['all', 'false', 'false'],
      ['token', '', "secret 'acme.token'"],
      ['region', '', "setting 'region'"],
    ])
  })

  it('asks the server once for a text, and not at all for an empty one', async () => {
    const sent = serve({ 'POST /specifications/outline': json(outlineAnswer({ id: 'Once' })) })
    expect((await readOutline(' ')).functions).toEqual([])
    expect((await readOutline('text once')).specificationId).toBe('Once')
    await readOutline('text once')
    expect(sent.map((request) => request.body)).toEqual(['text once'])
  })

  it('keeps the outline before while a new text is read, and when it cannot be read', async () => {
    serve({
      'POST /specifications/outline': ({ body }) =>
        body === 'text refused' ? json({ message: 'no' }, 500) : json(outlineAnswer({ id: body })),
    })
    const { result, rerender } = renderHook(({ text }) => useOutline(text), { initialProps: { text: 'text-a' } })
    await waitFor(() => expect(result.current.specificationId).toBe('text-a'))
    rerender({ text: 'text refused' })
    await act(() => new Promise((resolve) => setTimeout(resolve, 300)))
    expect(result.current.specificationId).toBe('text-a')
    rerender({ text: 'text-b' })
    await waitFor(() => expect(result.current.specificationId).toBe('text-b'))
  })

  it('gives the reason a function has no dry run', () => {
    const outline = outlineOf(
      outlineAnswer({
        functions: [
          { id: 'export', kind: 'journey' },
          { id: 'docs', kind: 'connector', connector: 'sharepoint' },
          { id: 'run', kind: 'get', process: true },
          { id: 'items', kind: 'feed', paging: { name: 'cursor', type: 'request', default: null } },
          PAGED,
        ],
      }),
    )
    expect(getDryRunRefusalReason(outline, 'export')).toBe('A dry run does not support a journey')
    expect(getDryRunRefusalReason(outline, 'docs')).toBe('A dry run does not support a connector')
    expect(getDryRunRefusalReason(outline, 'run')).toBe('A dry run does not support a function with a process step')
    expect(getDryRunRefusalReason(outline, 'items', {})).toBe('Enter the paging value')
    expect(getDryRunRefusalReason(outline, 'items', { cursor: 'abc' })).toBeNull()
    expect(getDryRunRefusalReason(outline, 'orders')).toBeNull()
  })
})
