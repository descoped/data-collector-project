import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { tokenStore } from '@/auth/token-store'
import { sessionStore } from '@/lib/session-store'
import { json, outlineAnswer, PAGED, renderWithQuery, serve } from '@/test-support'
import { Workbench } from './Workbench'
import { startForm, writeText } from './ways'

vi.mock('@tanstack/react-router', () => ({
  Link: ({ to, children, ...props }: { to: string; children: React.ReactNode }) => (
    <a href={to} {...props}>
      {children}
    </a>
  ),
}))

const PAGE = { orders: [{ id: 1001, customer: 'c-1' }, { id: 1002, customer: 'c-2' }], nextPage: 2 }

function guided() {
  const form = { ...startForm('pages'), id: 'AcmeOrders', name: 'orders', path: '/orders' }
  sessionStore.loadIntoEditor({
    text: writeText('pages', form),
    label: 'Pages of an API',
    guide: { way: 'pages', form, detached: false },
    defaultFunction: 'orders',
  })
}

describe('the workbench', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    tokenStore.resetForTests('http://127.0.0.1:9995')
    tokenStore.setCredentials('http://127.0.0.1:9995', 'test-token', false)
    sessionStore.clearAll()
  })

  it('writes the text from the steps, and leaves the steps once the text is changed by hand', async () => {
    serve({ 'POST /specifications/validate': json({ valid: true, diagnostics: [] }),
      'POST /specifications/outline': json(outlineAnswer({ id: 'AcmeOrders', functions: [PAGED] })) })
    guided()
    const user = userEvent.setup()
    renderWithQuery(<Workbench forcePlainEditor validationDebounceMs={5} />)

    await user.type(screen.getByLabelText('Topic'), 'acme-orders')
    expect(sessionStore.getEditorDraft().text).toContain('topic "acme-orders"')
    expect(await screen.findByText('valid')).toBeInTheDocument()

    await user.type(screen.getByLabelText('Specification text'), '// mine')
    expect(sessionStore.getEditorDraft().guide?.detached).toBe(true)
    expect(screen.getByText(/the steps no longer update it/i)).toBeInTheDocument()
    expect(screen.getByLabelText('Topic')).toBeDisabled()

    await user.click(screen.getByRole('button', { name: /regenerate from the steps/i }))
    expect(sessionStore.getEditorDraft().text).not.toContain('// mine')
    expect(sessionStore.getEditorDraft().guide?.detached).toBe(false)
  })

  it('fetches one answer of the source and fills the queries from what is chosen in it', async () => {
    const sent = serve({
      'POST /specifications/validate': json({ valid: true, diagnostics: [] }),
      'POST /specifications/outline': json(outlineAnswer({ id: 'AcmeOrders', functions: [PAGED] })),
      'POST /specifications/probe': json({
        function: 'orders',
        request: { method: 'GET', url: 'https://api.example.com/orders?page=1', headers: {} },
        response: {
          status: 200,
          finalUrl: 'https://api.example.com/orders?page=1',
          redirects: 0,
          headers: {},
          contentType: 'application/json',
          bytes: 80,
          truncated: false,
          body: JSON.stringify(PAGE),
          bodyBase64: null,
        },
        failure: null,
        diagnostics: [],
      }),
    })
    guided()
    const user = userEvent.setup()
    renderWithQuery(<Workbench forcePlainEditor validationDebounceMs={5} />)

    await user.click(screen.getByRole('button', { name: /The entries of a page/ }))
    await user.click(screen.getByRole('tab', { name: /Sample/ }))
    await user.click(screen.getByRole('button', { name: 'Fetch one response' }))

    const probe = await waitFor(() => {
      const found = sent.find((request) => request.path === '/specifications/probe')
      expect(found).toBeDefined()
      return found!
    })
    expect(probe.search.get('function')).toBe('orders')
    expect(JSON.parse(probe.body).specification).toContain('feed orders "/orders?page=${page}"')

    await user.click(await screen.findByRole('button', { name: 'These are the entries' }))
    expect(sessionStore.getEditorDraft().text).toContain("items jq '.orders[]' key")

    // the first field of an entry is its id
    await user.click(screen.getAllByRole('button', { name: 'This is the unique key' })[0]!)
    expect(sessionStore.getEditorDraft().text).toContain("items jq '.orders[]' key jq '.id' {")

    await user.click(screen.getByRole('button', { name: 'Next: The next page' }))
    await user.click(screen.getByRole('tab', { name: /Sample/ }))
    await user.click(screen.getByRole('button', { name: 'This is the next page' }))
    expect(sessionStore.getEditorDraft().text).toContain("next page = jq '.nextPage'")
  })

  it('sends the parameters of the Run tab with the fetch, and only the arguments the function takes', async () => {
    const sent = serve({
      'POST /specifications/validate': json({ valid: true, diagnostics: [] }),
      'POST /specifications/outline': json(outlineAnswer({ id: 'AcmeOrders', functions: [PAGED] })),
      'POST /specifications/probe': json({ function: 'orders', request: null, response: null, failure: 'no', diagnostics: [] }),
    })
    guided()
    sessionStore.setEditorDraft({
      settings: { parameters: { since: '2026-01-01', unset: '' } },
      defaultArguments: { page: 3, other: 'x' },
    })
    const user = userEvent.setup()
    renderWithQuery(<Workbench forcePlainEditor validationDebounceMs={5} show="sample" />)

    await user.click(screen.getByRole('button', { name: 'Fetch one response' }))
    const probe = await waitFor(() => {
      const found = sent.find((request) => request.path === '/specifications/probe')
      expect(found).toBeDefined()
      return found!
    })
    const body = JSON.parse(probe.body)
    expect(body.parameters).toEqual({ since: '2026-01-01' })
    expect(body.arguments).toEqual({ page: 3 })
  })

  it('fetches one page of a crawl, at the URL of the draft', async () => {
    const sent = serve({
      'POST /specifications/validate': json({ valid: true, diagnostics: [] }),
      'POST /specifications/outline': json(outlineAnswer({ id: 'AcmeSite', functions: [{ id: 'site', kind: 'crawl' }] })),
      'POST /specifications/probe': json({ function: 'site', request: null, response: null, failure: 'crawl.disallowed: no', diagnostics: [] }),
    })
    const form = { ...startForm('site'), id: 'AcmeSite', name: 'site' }
    sessionStore.loadIntoEditor({
      text: writeText('site', form),
      label: 'A web site',
      guide: { way: 'site', form, detached: false },
      defaultFunction: 'site',
      defaultArguments: { url: 'https://api.example.com/docs/a', depth: 1 },
    })
    renderWithQuery(<Workbench forcePlainEditor validationDebounceMs={5} show="sample" />)

    expect(await screen.findByText(/fetches robots.txt and the first page of/)).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Fetch one response' }))
    const probe = await waitFor(() => {
      const found = sent.find((request) => request.path === '/specifications/probe')
      expect(found).toBeDefined()
      return found!
    })
    expect(JSON.parse(probe.body).arguments).toEqual({ url: 'https://api.example.com/docs/a' })
    expect(await screen.findByText(/crawl.disallowed/)).toBeInTheDocument()
  })

  it('offers no fetch of one answer for a journey, and says how to see what it collects', async () => {
    serve({ 'POST /specifications/validate': json({ valid: true, diagnostics: [] }),
      'POST /specifications/outline': json(outlineAnswer({ id: 'AcmeOrders', functions: [{ id: 'site', kind: 'journey' }] })) })
    const form = { ...startForm('site'), id: 'AcmeExport', name: 'site' }
    sessionStore.loadIntoEditor({
      text: writeText('site', form),
      label: 'A web site',
      guide: { way: 'site', form, detached: false },
      defaultFunction: 'site',
    })
    renderWithQuery(<Workbench forcePlainEditor validationDebounceMs={5} show="sample" />)

    expect(await screen.findByText(/One response cannot be fetched for a journey/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Fetch one response' })).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Paste a response' })).toBeInTheDocument()
  })

  it('says why there is no sample when the source cannot be asked', async () => {
    serve({
      'POST /specifications/validate': json({ valid: true, diagnostics: [] }),
      'POST /specifications/outline': json(outlineAnswer({ id: 'AcmeOrders', functions: [PAGED] })),
      'POST /specifications/probe': json({
        function: 'orders',
        request: null,
        response: null,
        failure: 'address.private: the host resolves to a private address',
        diagnostics: [],
      }),
    })
    guided()
    const user = userEvent.setup()
    renderWithQuery(<Workbench forcePlainEditor validationDebounceMs={5} show="sample" />)

    await user.click(screen.getByRole('button', { name: 'Fetch one response' }))
    expect(await screen.findByText(/the host resolves to a private address/)).toBeInTheDocument()
    expect(sessionStore.getEditorDraft().savedAnswers).toHaveLength(0)
  })

  it('saves under a name, then again only against the text it saved, and says when another text is there', async () => {
    let stored = ''
    const sent = serve({
      'POST /specifications/validate': json({ valid: true, diagnostics: [] }),
      'POST /specifications/outline': json(outlineAnswer({ id: 'AcmeOrders', functions: [PAGED] })),
      'PUT /specifications': ({ url, body, headers }) => {
        const match = headers.get('If-Match')
        if (match && match !== '"etag-1"') return json({ message: 'the stored text is another' }, 412)
        stored = body
        return json({ name: decodeURIComponent(url.pathname.split('/').pop()!), bytes: body.length, modified: '2026-12-23T10:00:00Z', etag: '"etag-1"' })
      },
    })
    guided()
    const user = userEvent.setup()
    renderWithQuery(<Workbench forcePlainEditor validationDebounceMs={5} />)

    expect(screen.getByText('not saved')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Save' }))
    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).getByLabelText('Name')).toHaveValue('acme-orders')
    await user.click(within(dialog).getByRole('button', { name: 'Save' }))

    await waitFor(() => expect(sessionStore.getEditorDraft().stored?.name).toBe('acme-orders'))
    expect(stored).toContain('specification AcmeOrders')
    expect(sent.find((request) => request.method === 'PUT')?.headers.get('If-None-Match')).toBe('*')
    expect(screen.getByText('saved')).toBeInTheDocument()

    await user.type(screen.getByLabelText('Topic'), 'x')
    await user.click(screen.getByRole('button', { name: 'Save' }))
    await waitFor(() => expect(sent.filter((request) => request.method === 'PUT')).toHaveLength(2))
    expect(sent.filter((request) => request.method === 'PUT')[1]?.headers.get('If-Match')).toBe('"etag-1"')

    // another text was stored meanwhile: the etag the workbench holds is no longer the server's
    sessionStore.setEditorDraft({ stored: { ...sessionStore.getEditorDraft().stored!, etag: 'stale' } })
    await user.type(screen.getByLabelText('Topic'), 'y')
    await user.click(screen.getByRole('button', { name: 'Save' }))
    expect(await screen.findByText(/changed on the server since you opened it/)).toBeInTheDocument()
    expect(stored).not.toContain('topic "xy"')
  })

  it('says when the name is in use, and replaces the text there only when asked', async () => {
    const sent = serve({
      'POST /specifications/validate': json({ valid: true, diagnostics: [] }),
      'POST /specifications/outline': json(outlineAnswer({ id: 'AcmeOrders', functions: [PAGED] })),
      'PUT /specifications': ({ headers }) =>
        headers.get('If-None-Match')
          ? json({ message: 'the name is in use' }, 412)
          : json({ name: 'acme-orders', bytes: 1, modified: '2026-12-23T10:00:00Z', etag: '"etag-2"' }),
    })
    guided()
    const user = userEvent.setup()
    renderWithQuery(<Workbench forcePlainEditor validationDebounceMs={5} />)

    await user.click(screen.getByRole('button', { name: 'Save' }))
    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).queryByRole('button', { name: 'Replace' })).not.toBeInTheDocument()
    await user.click(within(dialog).getByRole('button', { name: 'Save' }))

    expect(await within(dialog).findByRole('alert')).toHaveTextContent('already stored under this name')
    expect(sessionStore.getEditorDraft().stored).toBeNull()
    await user.click(within(dialog).getByRole('button', { name: 'Replace' }))

    await waitFor(() => expect(sessionStore.getEditorDraft().stored?.name).toBe('acme-orders'))
    const puts = sent.filter((request) => request.method === 'PUT')
    expect(puts.map((request) => request.headers.get('If-None-Match'))).toEqual(['*', null])
    expect(puts[1]?.headers.get('If-Match')).toBeNull()
  })

  it('shows the check of the server and what a text without steps holds', async () => {
    serve({
      'POST /specifications/validate': json(
        {
          valid: false,
          diagnostics: [
            { severity: 'ERROR', code: 'spec.feature-not-used', address: null, field: null, range: null, line: 2, column: 3, message: "the text uses 'jq' and does not name it" },
          ],
        },
        400,
      ),
      'POST /specifications/outline': json(outlineAnswer({ id: 'Odd', functions: [{ id: 'list', kind: 'get' }] })),
    })
    sessionStore.loadIntoEditor({ text: 'specification Odd "odd" {\n  uses api 1\n  topic "odd"\n  get list "/x" {\n  }\n}\n' })
    renderWithQuery(<Workbench forcePlainEditor validationDebounceMs={5} />)

    expect(await screen.findByText("the text uses 'jq' and does not name it")).toBeInTheDocument()
    expect(screen.getByText('1 error')).toBeInTheDocument()
    const outline = screen.getByRole('complementary', { name: 'Outline' })
    expect(await within(outline).findByText('Odd')).toBeInTheDocument()
    expect(within(outline).getByText('list')).toBeInTheDocument()
  })
})
