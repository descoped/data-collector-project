import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { tokenStore } from '@/auth/token-store'
import { ACME_GALLERY } from '@/generated/acme-gallery'
import { outlineOf } from '@/lib/outline'
import { outlineAnswer, PAGED } from '@/test-support'
import { DryRunPanel } from './DryRunPanel'

vi.mock('@tanstack/react-router', () => ({
  Link: ({
    children,
    to,
    search,
    ...rest
  }: {
    children: React.ReactNode
    to: string
    search?: Record<string, string>
    [key: string]: unknown
  }) => {
    const query = search ? `?${new URLSearchParams(search).toString()}` : ''
    return (
      <a href={`${to}${query}`} {...rest}>
        {children}
      </a>
    )
  },
}))

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

describe('DryRunPanel (FR-11, FR-12, FR-13, FR-47)', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    tokenStore.resetForTests('http://127.0.0.1:9995')
    tokenStore.setCredentials('http://127.0.0.1:9995', 'test-token', false)
  })

  it('disables Run with explicit reasons for journey, connector, process step, and missing feed paging value (FR-12)', async () => {
    const user = userEvent.setup()

    // 1. Journey spec
    const journeyEntry = ACME_GALLERY.find((e) => e.id === 'acme-export-journey')!
    const { rerender } = render(
      <DryRunPanel
        text={journeyEntry.text}
        parsed={outlineOf(
          outlineAnswer({
            functions: [
              { id: 'export', kind: 'journey' },
              { id: 'orders', kind: 'get', parameters: ['file'] },
            ],
          }),
        )}
        savedAnswers={journeyEntry.savedAnswers}
        defaultFunction="export"
      />,
    )
    expect(screen.getByText('A dry run does not support a journey')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Run dry run/i })).toBeDisabled()

    await user.selectOptions(screen.getByLabelText(/Function/i), 'orders')
    expect(screen.queryByText('A dry run does not support a journey')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Run dry run/i })).toBeEnabled()

    // 2. Connector spec
    const connectorSpec = 'specification Sp "SP" {\n  uses sharepoint 1\n  topic "sp"\n  sharepoint docs {\n    sites all\n  }\n}\n'
    rerender(
      <DryRunPanel
        text={connectorSpec}
        parsed={outlineOf(outlineAnswer({ functions: [{ id: 'docs', kind: 'connector', connector: 'sharepoint' }] }))}
        savedAnswers={[]}
      />,
    )
    expect(screen.getByText('A dry run does not support a connector')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Run dry run/i })).toBeDisabled()

    // 3. Process step
    const procSpec = 'specification P "P" {\n  uses api 1\n  topic "p"\n  source "https://api.example.com"\n  get run "/r" {\n    process custom\n  }\n}\n'
    rerender(
      <DryRunPanel
        text={procSpec}
        parsed={outlineOf(outlineAnswer({ functions: [{ id: 'run', kind: 'get', process: true }] }))}
        savedAnswers={[]}
      />,
    )
    expect(screen.getByText('A dry run does not support a function with a process step')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Run dry run/i })).toBeDisabled()

    // 4. Feed whose start is a request without paging value
    const reqStartFeed =
      'specification F "F" {\n  uses api 1, jq 1\n  topic "f"\n  source "https://api.example.com"\n  feed items "/items?c=${cursor}" {\n    start cursor = get "/c" jq \'.c\'\n    items jq \'.[]\' key jq \'.id\' {\n      store item\n    }\n  }\n}\n'
    rerender(
      <DryRunPanel
        text={reqStartFeed}
        parsed={outlineOf(
          outlineAnswer({
            functions: [{ id: 'items', kind: 'feed', paging: { name: 'cursor', type: 'request', default: null } }],
          }),
        )}
        savedAnswers={[]}
      />,
    )
    expect(screen.getByText('Enter the paging value')).toBeInTheDocument()
    expect(screen.getByText(/No sample yet/i)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Run dry run/i })).toBeDisabled()

    await user.type(screen.getByLabelText('cursor'), 'c-1')
    expect(screen.getByRole('button', { name: /Run dry run/i })).toBeEnabled()
  })

  it('sends bodyBase64 when toggled and renders HTML stored content strictly as escaped text (FR-11, FR-47)', async () => {
    const ordersEntry = ACME_GALLERY.find((e) => e.id === 'acme-orders-page')!
    const xssPayload = '<script>window.__xss=1</script><img src=x onerror="window.__xss=2">'

    let capturedBody: Record<string, unknown> | null = null
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (_input, init) => {
      capturedBody = JSON.parse(String(init?.body ?? '{}')) as Record<string, unknown>
      return jsonResponse({
        function: 'orders',
        request: {
          method: 'GET',
          url: 'https://api.example.com/orders?page=1',
          headers: { accept: ['application/json'] },
          auth: null,
          defaultHeaders: { 'User-Agent': 'data-collector/test' },
        },
        items: [
          {
            position: 'A-1001',
            stored: [
              {
                key: 'order',
                resourceType: 'entry',
                contentType: 'text/html',
                size: xssPayload.length,
                sha256: 'deadbeef',
                text: xssPayload,
                state: {},
              },
            ],
            calls: [],
          },
        ],
        calls: [],
        next: 2,
        endOfStream: false,
        ends: false,
        keptPage: null,
        failure: null,
        redirect: 'https://cdn.example.com/orders/1',
        crawl: null,
        limits: {
          host: 'api.example.com',
          atOnce: 4,
          spacingMillis: 250,
          start: 2,
          busyWhen: [429],
          blockedWhen: [451],
          blockedUnderBytes: null,
          cost: 1,
          state: null,
        },
        diagnostics: [],
      })
    })

    const user = userEvent.setup()
    const { container } = render(
      <DryRunPanel
        text={ordersEntry.text}
        parsed={outlineOf(outlineAnswer({ functions: [PAGED] }))}
        savedAnswers={ordersEntry.savedAnswers}
        defaultFunction={ordersEntry.defaultFunction}
      />,
    )

    // Toggle base64 mode and encode current body
    await user.click(screen.getByRole('switch', { name: /Send as base64/i }))
    await user.click(screen.getByRole('button', { name: /Encode current text/i }))
    await user.click(screen.getByRole('button', { name: /Run dry run/i }))

    expect(await screen.findByText('https://api.example.com/orders?page=1')).toBeInTheDocument()
    expect(screen.getByText('A-1001')).toBeInTheDocument()
    expect(screen.getByText(/deadbeef/)).toBeInTheDocument()
    expect(screen.getByText(/Redirect leads to origin/i)).toBeInTheDocument()
    expect(screen.getByText('https://cdn.example.com')).toBeInTheDocument()
    expect(screen.getByText('api.example.com')).toBeInTheDocument()

    // Base64 payload was sent as bodyBase64 (and not body)
    const sentResponse = (capturedBody as { response?: Record<string, unknown> } | null)?.response
    expect(typeof sentResponse?.bodyBase64).toBe('string')
    expect(sentResponse?.body).toBeUndefined()

    // FR-47: Stored HTML payload rendered strictly as plain text, zero <script> or <img> elements
    expect(screen.getByText(xssPayload)).toBeInTheDocument()
    expect(container.querySelector('script')).toBeNull()
    expect(container.querySelector('img')).toBeNull()
    expect((window as unknown as { __xss?: unknown }).__xss).toBeUndefined()
  })

  it('displays server 400 refusal message verbatim when server refuses dry run (FR-12)', async () => {
    const ordersEntry = ACME_GALLERY.find((e) => e.id === 'acme-orders-page')!
    vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(
      jsonResponse({ message: 'Status 429 is retried by retry while and cannot finish a dry run.' }, 400),
    )

    const user = userEvent.setup()
    render(
      <DryRunPanel
        text={ordersEntry.text}
        parsed={outlineOf(outlineAnswer({ functions: [PAGED] }))}
        savedAnswers={ordersEntry.savedAnswers}
        defaultFunction={ordersEntry.defaultFunction}
      />,
    )

    await user.click(screen.getByRole('button', { name: /Run dry run/i }))
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'Status 429 is retried by retry while and cannot finish a dry run.',
    )
  })
})
