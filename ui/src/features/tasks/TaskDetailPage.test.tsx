import type { ReactNode } from 'react'
import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createQueryClient } from '@/api/queries'
import { tokenStore } from '@/auth/token-store'
import { sessionStore } from '@/lib/session-store'
import { TaskDetailPage } from './TaskDetailPage'

const mockNavigate = vi.fn()

vi.mock('@tanstack/react-router', () => ({
  useNavigate: () => mockNavigate,
  Link: ({ to, children, className }: { to: string; children: ReactNode; className?: string }) => (
    <a href={to} className={className}>
      {children}
    </a>
  ),
}))

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

function renderWithQuery(ui: ReactNode) {
  const client = createQueryClient()
  return render(<QueryClientProvider client={client}>{ui}</QueryClientProvider>)
}

describe('TaskDetailPage (FR-04, FR-05, FR-06, FR-27, FR-36)', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    mockNavigate.mockReset()
    sessionStore.clearAll()
    tokenStore.resetForTests('http://127.0.0.1:9995')
    tokenStore.setCredentials('http://127.0.0.1:9995', 'test-token', false)
  })

  it('renders live request metrics, content-stream fields, Stop button, and FR-36 absent notice for a running task', async () => {
    const taskId = '33333333-3333-4333-8333-333333333333'
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input)
      if (url.endsWith('/tasks')) {
        return jsonResponse([
          {
            'task-id': taskId,
            'specification-id': 'acme-slow',
            description: 'Slow orders',
          },
        ])
      }
      return jsonResponse({
        status: 'UP',
        application: {},
        [`worker-${taskId}`]: {
          status: 'RUNNING',
          'worker-id': taskId,
          specificationId: 'acme-slow',
          name: 'Acme Slow Orders',
          started: new Date(Date.now() - 15_000).toISOString(),
          'start-function': 'feed',
          'start-function-id': 'orders-feed',
          'request-info': {
            'request-count': 42,
            'avg-requests-per-second': 2.75,
            'last-request-duration-millis': 110,
            'avg-request-duration-millis': 95,
            'retry-on-failure-count': 3,
            'prefetch-threshold': 10,
            'prefetch-count': 4,
            'expected-count': 200,
            'completed-count': 80,
          },
          'content-stream': {
            topic: 'acme-orders-topic',
            'start-position': 'ord-0001',
            'last-position': 'ord-0080',
            'last-seen': '2026-12-14T00:10:00Z',
            'page-document-count': 8,
            'page-entry-count': 80,
            'entry-document-count': 80,
            'published-position-count': 80,
            'last-page-document-write-duration-millis': 12,
            'avg-page-document-write-duration-millis': 9,
            'last-published-position-write-duration-millis': 5,
            'avg-published-position-write-duration-millis': 4,
          },
        },
        'worker-history': [],
      })
    })

    renderWithQuery(<TaskDetailPage taskId={taskId} />)

    expect(await screen.findByRole('heading', { name: 'acme-slow' })).toBeInTheDocument()
    expect(screen.getByText('42')).toBeInTheDocument()
    expect(screen.getByText('2.75 req/s')).toBeInTheDocument()
    expect(screen.getByText('110 ms')).toBeInTheDocument()
    expect(screen.getByText('95 ms')).toBeInTheDocument()
    expect(screen.getByText('4 / 10')).toBeInTheDocument()
    expect(screen.getByText('200')).toBeInTheDocument()
    expect(screen.getByText('acme-orders-topic')).toBeInTheDocument()
    expect(screen.getByText('ord-0001')).toBeInTheDocument()
    expect(screen.getByText('ord-0080')).toBeInTheDocument()
    expect(screen.getByText('12 ms / 9 ms')).toBeInTheDocument()
    expect(screen.getByText('5 ms / 4 ms')).toBeInTheDocument()

    // Stop button visible while running
    expect(screen.getByRole('button', { name: /^Stop$/i })).toBeInTheDocument()

    // FR-36 absent state
    expect(screen.getByText('Live logs and events are not available on this server')).toBeInTheDocument()
  })

  it('renders ended FAILED task from worker-history with failure cause and collapsed thread dump', async () => {
    const taskId = '44444444-4444-4444-8444-444444444444'
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input)
      if (url.endsWith('/tasks')) return jsonResponse([])
      return jsonResponse({
        status: 'UP',
        application: {},
        'worker-history': [
          {
            status: 'FAILED',
            'worker-id': taskId,
            specificationId: 'acme-broken',
            name: 'Acme Broken',
            started: '2026-12-14T00:00:00Z',
            ended: '2026-12-14T00:00:03Z',
            'failure-cause': 'Connection refused by source',
            'thread-dump': 'Thread "main" RUNNABLE\n  at Example.run(Example.java:10)',
          },
        ],
      })
    })

    const user = userEvent.setup()
    renderWithQuery(<TaskDetailPage taskId={taskId} />)

    expect(await screen.findByRole('heading', { name: 'acme-broken' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /^Stop$/i })).not.toBeInTheDocument()
    expect(screen.getByText('Connection refused by source')).toBeInTheDocument()
    expect(screen.queryByText(/Example\.java:10/)).not.toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: /Show thread dump/i }))
    expect(screen.getByText(/Example\.java:10/)).toBeInTheDocument()
  })

  it('shows not found state when task is neither running nor in history', async () => {
    const taskId = '55555555-5555-4555-8555-555555555555'
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input)
      if (url.endsWith('/tasks')) return jsonResponse([])
      return jsonResponse({ status: 'UP', application: {}, 'worker-history': [] })
    })

    renderWithQuery(<TaskDetailPage taskId={taskId} />)

    expect(await screen.findByRole('heading', { name: 'Task not found' })).toBeInTheDocument()
    expect(screen.getByText(/The server retains history only until it restarts/i)).toBeInTheDocument()
  })
})
