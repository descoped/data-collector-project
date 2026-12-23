import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { tokenStore } from '@/auth/token-store'
import { json, renderWithQuery, serve } from '@/test-support'
import { ContentPage } from './ContentPage'

vi.mock('@tanstack/react-router', () => ({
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

function message(n: number, contents = [{ key: 'order', type: 'application/json', bytes: 0 }]) {
  return {
    id: `0198c0de-0000-7000-8000-${String(n).padStart(12, '0')}`,
    position: String(1000 + n),
    timestamp: `2026-12-23T10:00:${String(n % 60).padStart(2, '0')}Z`,
    contents,
  }
}

const HEALTH = {
  status: 'UP',
  'worker-history': [{ status: 'RUNNING', 'content-stream': { topic: 'acme-orders' } }],
}

describe('the content of the topics', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    tokenStore.resetForTests('http://127.0.0.1:9995')
    tokenStore.setCredentials('http://127.0.0.1:9995', 'test-token', false)
  })

  it('lists the topics with their page topics folded in, and marks the ones a task writes to', async () => {
    serve({
      'GET /topics': json({ topics: [{ name: 'acme-orders' }, { name: 'acme-orders-pages' }, { name: 'acme-site' }] }),
      'GET /health': json(HEALTH),
    })
    renderWithQuery(<ContentPage />)

    const topics = await screen.findByRole('navigation', { name: 'Topics' })
    await waitFor(() => expect(within(topics).getAllByRole('link')).toHaveLength(2))
    expect(within(topics).getByRole('link', { name: /acme-orders/ })).toHaveAttribute('href', '/content/acme-orders')
    expect(within(topics).getByRole('link', { name: /acme-orders/ })).toHaveTextContent('live')
    expect(within(topics).getByRole('link', { name: /acme-site/ })).not.toHaveTextContent('live')
  })

  it('reads a topic a page at a time and shows a content as text, never as a page', async () => {
    const body = '{"id":1001,"note":"<img src=x onerror=alert(1)>"}'
    const first = Array.from({ length: 50 }, (_, index) =>
      message(index + 1, [
        { key: 'order', type: 'application/json', bytes: body.length },
        { key: 'manifest.json', type: 'application/json', bytes: 2 },
      ]),
    )
    const sent = serve({
      'GET /topics': json({ topics: [{ name: 'acme-orders' }] }),
      'GET /health': json({ status: 'UP' }),
      'GET /topics/acme-orders/messages': ({ url }) => {
        if (url.pathname.endsWith('/content/order')) return new Response(new TextEncoder().encode(body))
        if (url.pathname.includes('/content/')) return new Response(new TextEncoder().encode('{}'))
        if (url.searchParams.get('limit') === '1') return json({ topic: 'acme-orders', messages: [], end: false, last: message(51), encrypted: false })
        return url.searchParams.get('after')
          ? json({ topic: 'acme-orders', messages: [message(51)], end: true, last: message(51), encrypted: false })
          : json({ topic: 'acme-orders', messages: first, end: false, last: message(51), encrypted: false })
      },
    })
    const user = userEvent.setup()
    const { container } = renderWithQuery(<ContentPage topic="acme-orders" />)

    expect(await screen.findByRole('button', { name: /^1001/ })).toHaveAttribute('aria-current', 'true')
    expect(screen.getByText('50 shown')).toBeInTheDocument()

    // the content the source gave is chosen before the manifest dc wrote
    expect(await screen.findByRole('tab', { name: 'order' })).toHaveAttribute('aria-selected', 'true')
    expect(await screen.findByText('"<img src=x onerror=alert(1)>"')).toBeInTheDocument()
    expect(container.querySelector('img')).toBeNull()

    await user.click(screen.getByRole('button', { name: 'Read the next 50' }))
    expect(await screen.findByRole('button', { name: /^1051/ })).toBeInTheDocument()
    expect(screen.getByText('51 shown, to the end')).toBeInTheDocument()
    const next = sent.filter((request) => request.path.endsWith('/messages') && request.search.get('after'))
    expect(next[0]?.search.get('after')).toBe(first[49]!.id)
  })

  it('says why the content of an encrypted topic is not shown', async () => {
    serve({
      'GET /topics': json({ topics: [{ name: 'acme-session' }] }),
      'GET /health': json({ status: 'UP' }),
      'GET /topics/acme-session/messages': ({ url }) =>
        url.pathname.includes('/content/')
          ? json({ message: 'the content store encrypts its content' }, 403)
          : json({ topic: 'acme-session', messages: [message(1)], end: true, last: message(1), encrypted: true }),
    })
    renderWithQuery(<ContentPage topic="acme-session" />)

    expect(await screen.findByText('encrypted')).toBeInTheDocument()
    expect(await screen.findByText(/data\.collector\.content\.browse\.encrypted/)).toBeInTheDocument()
  })

  it('shows a document that is not text by its first bytes', async () => {
    serve({
      'GET /topics': json({ topics: [{ name: 'acme-files' }] }),
      'GET /health': json({ status: 'UP' }),
      'GET /topics/acme-files/messages': ({ url }) =>
        url.pathname.includes('/content/')
          ? new Response(new Uint8Array([0x25, 0x50, 0x44, 0x46, 0x00, 0x01, 0x02, 0xff]))
          : json({
              topic: 'acme-files',
              messages: [message(1, [{ key: 'file', type: 'application/pdf', bytes: 8 }])],
              end: true,
              last: message(1),
              encrypted: false,
            }),
    })
    renderWithQuery(<ContentPage topic="acme-files" />)

    expect(await screen.findByText(/Not text\. The first bytes are shown/)).toBeInTheDocument()
    expect(screen.getByText(/25 50 44 46 00 01 02 ff/)).toBeInTheDocument()
  })
})
