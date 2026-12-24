import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { tokenStore } from '@/auth/token-store'
import { sessionStore } from '@/lib/session-store'
import { json, outlineAnswer, PAGED, renderWithQuery, serve } from '@/test-support'
import { SpecificationsPage } from './SpecificationsPage'

const navigate = vi.fn()

vi.mock('@tanstack/react-router', () => ({
  useNavigate: () => navigate,
  Link: ({
    to,
    params,
    children,
    ...props
  }: {
    to: string
    params?: Record<string, string>
    children: React.ReactNode
  }) => (
    <a href={Object.entries(params ?? {}).reduce((path, [key, value]) => path.replace(`$${key}`, value), to)} {...props}>
      {children}
    </a>
  ),
}))

// the text is shown in a plain editor: Monaco needs a browser
vi.mock('@/features/editor', () => ({
  SpecEditor: ({ value }: { value: string }) => <pre data-testid="text">{value}</pre>,
}))

const TEXT = [
  'specification AcmeOrders "The orders of the Acme API" {',
  '  uses api 1, jq 1',
  '  topic "acme-orders"',
  "  parameter token = secret 'acme.token'",
  '  parameter since = "2026-11-01T00:00:00Z"',
  '',
  '  feed orders "https://api.example.com/orders?page=${page}" {',
  '    start page = 1',
  "    items jq '.orders[]' key jq '.id' {",
  '      store order',
  '    }',
  "    next page = jq '.nextPage'",
  '  }',
  '}',
  '',
].join('\n')

const ENTRY = { name: 'acme-orders', bytes: TEXT.length, modified: '2026-12-23T10:00:00Z', etag: '"abc"' }

describe('the stored specifications', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    navigate.mockReset()
    tokenStore.resetForTests('http://127.0.0.1:9995')
    tokenStore.setCredentials('http://127.0.0.1:9995', 'test-token', false)
    sessionStore.clearAll()
  })

  it('names the key when the server keeps none', async () => {
    serve({ 'GET /specifications': json({ message: 'data.collector.specifications.directory is not set' }, 404) })
    renderWithQuery(<SpecificationsPage />)

    expect(await screen.findByText('This server stores no specifications')).toBeInTheDocument()
    expect(screen.getByText('data.collector.specifications.directory')).toBeInTheDocument()
  })

  it('reads one as a document and opens it in the workbench as the text the server holds', async () => {
    serve({
      'POST /specifications/outline': json(
        outlineAnswer({
          id: 'AcmeOrders',
          name: 'The orders of the Acme API',
          topic: 'acme-orders',
          parameters: [
            { name: 'since', default: '2026-01-01' },
            { name: 'token', type: 'secret', default: "secret 'acme.token'" },
          ],
          functions: [PAGED],
        }),
      ),
      'GET /specifications': ({ url }) =>
        url.pathname === '/specifications'
          ? json({ specifications: [ENTRY, { ...ENTRY, name: 'acme-site' }] })
          : new Response(TEXT, { headers: { ETag: '"abc"', 'Last-Modified': 'Wed, 23 Dec 2026 10:00:00 GMT' } }),
    })
    const user = userEvent.setup()
    renderWithQuery(<SpecificationsPage name="acme-orders" />)

    const list = await screen.findByRole('navigation', { name: 'Stored specifications' })
    await waitFor(() => expect(within(list).getAllByRole('link')).toHaveLength(2))
    expect(await screen.findByRole('heading', { name: 'AcmeOrders' })).toBeInTheDocument()
    expect(screen.getByText('The orders of the Acme API')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'acme-orders' })).toHaveAttribute('href', '/content/acme-orders')
    // what a task may give it, each with its default: a secret by its name, never its value
    expect(screen.getByText("secret 'acme.token'")).toBeInTheDocument()
    expect(screen.getByText('since')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Open in the workbench' }))
    const draft = sessionStore.getEditorDraft()
    expect(draft.text).toBe(TEXT)
    expect(draft.stored).toEqual({ name: 'acme-orders', etag: 'abc', text: TEXT })
    expect(sessionStore.isDirty()).toBe(false)
    expect(navigate).toHaveBeenCalledWith({ to: '/author' })
  })

  it('deletes one only after it is confirmed', async () => {
    const sent = serve({
      'GET /specifications': ({ url }) =>
        url.pathname === '/specifications' ? json({ specifications: [ENTRY] }) : new Response(TEXT, { headers: { ETag: '"abc"' } }),
      'DELETE /specifications': new Response(null, { status: 204 }),
    })
    const user = userEvent.setup()
    renderWithQuery(<SpecificationsPage name="acme-orders" />)

    await user.click(await screen.findByRole('button', { name: 'Delete' }))
    expect(sent.some((request) => request.method === 'DELETE')).toBe(false)
    const dialog = await screen.findByRole('alertdialog').catch(() => screen.findByRole('dialog'))
    await user.click(within(dialog).getByRole('button', { name: /delete/i }))

    await waitFor(() => expect(sent.some((request) => request.method === 'DELETE' && request.path === '/specifications/acme-orders')).toBe(true))
    expect(navigate).toHaveBeenCalledWith({ to: '/specifications' })
  })
})
