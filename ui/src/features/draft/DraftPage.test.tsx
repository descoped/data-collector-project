import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { tokenStore } from '@/auth/token-store'
import { sessionStore } from '@/lib/session-store'
import { DraftPage } from './DraftPage'

const mockNavigate = vi.fn()

vi.mock('@tanstack/react-router', () => ({
  useNavigate: () => mockNavigate,
  Link: ({
    children,
    to,
    ...rest
  }: {
    children: React.ReactNode
    to: string
    [key: string]: unknown
  }) => (
    <a href={to} {...rest}>
      {children}
    </a>
  ),
}))

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

describe('DraftPage (FR-24)', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    mockNavigate.mockReset()
    sessionStore.clearAll()
    tokenStore.resetForTests('http://127.0.0.1:9995')
    tokenStore.setCredentials('http://127.0.0.1:9995', 'test-token', false)
  })

  it('shows clean absent state with just draft CLI hint when POST /specifications/draft returns 404', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(new Response('', { status: 404 }))
    const user = userEvent.setup()

    render(<DraftPage />)

    await user.click(screen.getByRole('button', { name: /acme-openapi\.yaml/i }))

    expect(
      await screen.findByText('Drafting is not available on this server'),
    ).toBeInTheDocument()
    expect(
      screen.getByText(/just draft examples\/compose\/acme\/acme-openapi\.yaml/i),
    ).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Open in editor/i })).not.toBeInTheDocument()
  })

  it('lists resources, shows warnings and notes, and opens drafted text in editor on 200', async () => {
    const draftedSpec = 'specification AcmeOrders "Orders" {\n  uses api 1, jq 1\n  topic "orders"\n}\n'

    vi.spyOn(globalThis, 'fetch')
      .mockResolvedValueOnce(
        jsonResponse({
          reader: 'OpenAPI 3',
          resources: [
            { resource: '/orders', description: 'List Acme orders' },
            { resource: '/customers', description: 'List Acme customers' },
          ],
        }),
      )
      .mockResolvedValueOnce(
        jsonResponse({
          reader: 'OpenAPI 3',
          resources: [
            { resource: '/orders', description: 'List Acme orders' },
            { resource: '/customers', description: 'List Acme customers' },
          ],
          specification: draftedSpec,
          warnings: ['Pagination parameter guessed from query name.'],
          notes: [{ line: 3, message: 'Check topic name before running.' }],
        }),
      )

    const user = userEvent.setup()
    render(<DraftPage />)

    await user.click(screen.getByRole('button', { name: /acme-openapi\.yaml/i }))

    expect(await screen.findByText('OpenAPI 3')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: /\/orders/i }))

    expect(
      await screen.findByText('Pagination parameter guessed from query name.'),
    ).toBeInTheDocument()
    expect(screen.getByText('Check topic name before running.')).toBeInTheDocument()
    expect(screen.getByText(/Line 3/)).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: /Open in editor/i }))

    await waitFor(() => {
      expect(sessionStore.getEditorDraft().text).toBe(draftedSpec)
    })
    expect(mockNavigate).toHaveBeenCalledWith({ to: '/editor' })
  })

  it('shows the reader refusal message without echoing uploaded document text on 400', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(
      jsonResponse({ message: 'Not an OpenAPI or OData document.' }, 400),
    )

    const user = userEvent.setup()
    render(<DraftPage />)

    const fileInput = screen.getByLabelText(/Upload OpenAPI or OData file/i)
    const secretMarker = 'UNIQUE_RAW_DOCUMENT_TEXT_SHOULD_NOT_ECHO'
    const file = new File([secretMarker], 'bad.yaml', { type: 'application/yaml' })
    await user.upload(fileInput, file)

    expect(await screen.findByRole('alert')).toHaveTextContent('Not an OpenAPI or OData document.')
    expect(screen.queryByText(secretMarker)).not.toBeInTheDocument()
  })
})
