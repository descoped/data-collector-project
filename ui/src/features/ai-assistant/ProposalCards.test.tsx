import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { tokenStore } from '@/auth/token-store'
import { sessionStore } from '@/lib/session-store'
import { json, outlineAnswer, PAGED, serve } from '@/test-support'
import { ProposalCards } from './ProposalCards'
import { uiWorkbenchBridge } from './ui-workbench-bridge'

vi.mock('@tanstack/react-router', () => ({ useNavigate: () => vi.fn() }))

const TEXT = `specification Orders "orders" {
  uses api 1, jq 1
  topic "orders"
  source "https://api.example.com"

  feed orders "/orders?page=\${page}" {
    start page = 1
    items jq '.orders[]' key jq '.id' {
      store order
    }
    next page = jq '.nextPage'
  }
}
`

const PROPOSAL = {
  kind: 'action' as const,
  payload: {
    action: 'confirm_fetch_sample' as const,
    label: 'Fetch one response of orders',
    reason: 'To see the entries of a page.',
    target: 'orders',
    arguments: { page: 2 },
  },
}

describe('a fetch of one answer the assistant proposed', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    tokenStore.resetForTests('http://127.0.0.1:9995')
    tokenStore.setCredentials('http://127.0.0.1:9995', 'test-token', false)
    sessionStore.clearAll()
    sessionStore.loadIntoEditor({ text: TEXT, label: 'orders' })
  })

  it('sends nothing until the operator clicks, then fetches for the text in the editor and keeps the sample', async () => {
    const sent = serve({
      'POST /specifications/outline': json(outlineAnswer({ functions: [PAGED] })),
      'POST /specifications/probe': json({
        function: 'orders',
        request: { method: 'GET', url: 'https://api.example.com/orders?page=2', headers: {} },
        response: {
          status: 200,
          finalUrl: 'https://api.example.com/orders?page=2',
          redirects: 0,
          headers: {},
          contentType: 'application/json',
          bytes: 13,
          truncated: false,
          body: '{"orders":[]}',
          bodyBase64: null,
        },
        failure: null,
        diagnostics: [],
      }),
    })
    const user = userEvent.setup()
    render(<ProposalCards proposals={[PROPOSAL]} />)

    expect(screen.getByText('To see the entries of a page.')).toBeInTheDocument()
    expect(screen.getByText(/to its source, once\. Nothing is stored\./)).toHaveTextContent(
      'The assistant can then read the response, and what it reads is sent to the model vendor.',
    )
    const button = screen.getByRole('button', { name: 'Fetch one response of orders' })
    await waitFor(() => expect(button).toBeEnabled())
    const probes = () => sent.filter((request) => request.path === '/specifications/probe')
    expect(probes()).toHaveLength(0)

    await user.click(button)

    const probe = await waitFor(() => {
      expect(probes()).toHaveLength(1)
      return probes()[0]!
    })
    expect(probe.search.get('function')).toBe('orders')
    expect(JSON.parse(probe.body)).toEqual({ specification: TEXT, arguments: { page: 2 } })
    expect(await screen.findByRole('status')).toHaveTextContent('Fetched: 200 from https://api.example.com/orders?page=2')
    expect(screen.getByRole('button', { name: 'Fetched' })).toBeDisabled()
    expect(sessionStore.getEditorDraft().savedAnswers[0]).toMatchObject({ status: 200, body: '{"orders":[]}' })
  })

  it('says so when the request is not a read, before it can be sent', async () => {
    serve({ 'POST /specifications/outline': json(outlineAnswer({ functions: [{ id: 'orders', kind: 'post' }] })) })
    sessionStore.setEditorDraft({ text: TEXT.replace('feed orders "/orders?page=${page}" {\n    start page = 1', 'post orders "/orders" {') })
    render(<ProposalCards proposals={[PROPOSAL]} />)

    expect(screen.getByRole('button', { name: 'Fetch one response of orders' })).toBeDisabled()
    expect(await screen.findByText(/Sends the post request of/)).toHaveTextContent('A post may change something at the source.')
  })

  it('says why there is no sample, and can be tried again', async () => {
    serve({
      'POST /specifications/outline': json(outlineAnswer({ functions: [PAGED] })),
      'POST /specifications/probe': json({
        function: 'orders',
        request: null,
        response: null,
        failure: 'address.private: the host resolves to a private address',
        diagnostics: [],
      }),
    })
    const user = userEvent.setup()
    render(<ProposalCards proposals={[PROPOSAL]} />)

    const button = screen.getByRole('button', { name: 'Fetch one response of orders' })
    await waitFor(() => expect(button).toBeEnabled())
    await user.click(button)

    expect(await screen.findByRole('status')).toHaveTextContent('the host resolves to a private address')
    expect(screen.getByRole('button', { name: 'Fetch one response of orders' })).toBeEnabled()
    expect(sessionStore.getEditorDraft().savedAnswers).toHaveLength(0)
  })
})

describe('the assistant and the stored specifications', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    tokenStore.resetForTests('http://127.0.0.1:9995')
    tokenStore.setCredentials('http://127.0.0.1:9995', 'test-token', false)
    sessionStore.clearAll()
    sessionStore.loadIntoEditor({ text: TEXT, label: 'orders' })
  })

  const stored = { name: 'orders', bytes: 10, modified: '2026-12-23T10:00:00Z', etag: '"abc"' }

  it('saves under a new name, and never replaces a stored text the operator did not open', async () => {
    const sent = serve({
      'PUT /specifications': ({ url }) =>
        url.pathname.endsWith('/orders')
          ? json({ message: 'the name is in use' }, 412)
          : json({ ...stored, name: 'orders-2' }),
    })

    const taken = await uiWorkbenchBridge.executeToolCall('ui_manage_specifications', { action: 'save', name: 'orders' })
    expect(taken).toMatchObject({ ok: false, summary: 'A specification named "orders" is already stored' })
    expect(sent.map((request) => request.headers.get('If-None-Match'))).toEqual(['*'])

    const saved = await uiWorkbenchBridge.executeToolCall('ui_manage_specifications', { action: 'save', name: 'orders-2' })
    expect(saved).toMatchObject({ ok: true })
    const put = sent.at(-1)!
    expect(put.path).toBe('/specifications/orders-2')
    expect(put.headers.get('If-None-Match')).toBe('*')
  })

  it('saves the text that is open again only while the server holds what was opened', async () => {
    const sent = serve({ 'PUT /specifications': json(stored) })
    sessionStore.setEditorDraft({ stored: { name: 'orders', etag: '"abc"', text: TEXT } })

    const saved = await uiWorkbenchBridge.executeToolCall('ui_manage_specifications', { action: 'save', name: null })
    expect(saved).toMatchObject({ ok: true })
    expect(sent).toHaveLength(1)
    expect(sent[0]!.headers.get('If-Match')).toBe('"abc"')
  })
})
