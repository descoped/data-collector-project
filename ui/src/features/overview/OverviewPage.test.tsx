import type { ReactNode } from 'react'
import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createQueryClient } from '@/api/queries'
import { tokenStore } from '@/auth/token-store'
import { OverviewPage } from './OverviewPage'

vi.mock('@tanstack/react-router', () => ({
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

const HEALTH_UP = {
  status: 'UP',
  application: {
    status: 'UP',
    host: '127.0.0.1',
    port: 9990,
    since: '2026-12-14T00:00:00Z',
    now: '2026-12-14T00:10:00Z',
    uptime: '10m',
  },
  'worker-history': [
    {
      status: 'COMPLETED',
      'worker-id': '11111111-1111-4111-8111-111111111111',
      specificationId: 'acme-orders',
      name: 'Acme Orders',
    },
  ],
  'host-state-store': {
    store: 'local',
    hosts: 2,
    failures: 0,
    shared: false,
    reachable: true,
    fallback: 0,
    egress: '',
  },
}

describe('OverviewPage (FR-02)', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    tokenStore.resetForTests('http://127.0.0.1:9995')
    tokenStore.setCredentials('http://127.0.0.1:9995', 'test-token', false)
  })

  it('shows loading state before health resolves', () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(() => new Promise(() => {}))

    renderWithQuery(<OverviewPage />)

    expect(screen.getByText('Loading server status')).toBeInTheDocument()
  })

  it('renders UP status, alive & ready lamps with labels, summary cards, and quick CTAs', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input)
      if (url.endsWith('/health/alive')) return new Response('', { status: 200 })
      if (url.endsWith('/health/ready')) return new Response('', { status: 200 })
      if (url.endsWith('/tasks')) {
        return jsonResponse([
          {
            'task-id': '22222222-2222-4222-8222-222222222222',
            'specification-id': 'acme-slow',
            description: 'Slow orders',
          },
        ])
      }
      if (url.endsWith('/limits')) {
        return jsonResponse({
          hosts: [
            {
              host: 'acme.example.com',
              limit: 4,
              inFlight: 1,
              waiting: 0,
              spacingMillis: 100,
              pauseMillis: 0,
              block: null,
              tasks: 1,
              tasksEnded: 0,
              ceiling: null,
              stored: true,
              share: null,
              instances: 1,
              fallback: false,
              shared: false,
              egress: null,
              storeRead: null,
              budgets: [],
            },
          ],
        })
      }
      return jsonResponse(HEALTH_UP)
    })

    renderWithQuery(<OverviewPage />)

    expect(await screen.findByText('127.0.0.1:9990 · up 10m')).toBeInTheDocument()
    expect(screen.getAllByText('UP').length).toBeGreaterThanOrEqual(2)
    expect(screen.getAllByText('Alive').length).toBeGreaterThanOrEqual(2)
    expect(screen.getAllByText('Ready').length).toBeGreaterThanOrEqual(2)
    expect(screen.getByText('1 task running now.')).toBeInTheDocument()
    expect(screen.getByText('1 completed · 0 canceled · 0 failed')).toBeInTheDocument()
    expect(screen.getByText('1 in flight · 0 paused · 0 blocked')).toBeInTheDocument()
    expect(screen.getByText('Reachable')).toBeInTheDocument()

    expect(screen.getByRole('link', { name: /Open Editor/i })).toHaveAttribute('href', '/editor')
    expect(screen.getAllByRole('link', { name: /View Tasks/i })[0]).toHaveAttribute('href', '/tasks')
    expect(screen.getAllByRole('link', { name: /View Hosts/i })[0]).toHaveAttribute('href', '/hosts')
    expect(screen.getByRole('link', { name: /Guided Demo/i })).toHaveAttribute('href', '/demo')
  })

  it('shows "not ready" when /health/ready returns 503', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input)
      if (url.endsWith('/health/alive')) return new Response('', { status: 200 })
      if (url.endsWith('/health/ready')) return new Response('', { status: 503 })
      if (url.endsWith('/tasks')) return jsonResponse([])
      if (url.endsWith('/limits')) return jsonResponse({ hosts: [] })
      return jsonResponse(HEALTH_UP)
    })

    renderWithQuery(<OverviewPage />)

    expect(await screen.findByText('not ready')).toBeInTheDocument()
    expect(screen.getByText(/Ready probe answered 503/i)).toBeInTheDocument()
  })

  it('shows "Server not reachable" when health request fails', async () => {
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('Failed to fetch'))

    renderWithQuery(<OverviewPage />)

    expect(await screen.findByRole('alert')).toHaveTextContent('Server not reachable')
    expect(screen.getByRole('button', { name: /Retry/i })).toBeInTheDocument()
  })

  it('highlights unreachable host-state store with explicit text label', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input)
      if (url.endsWith('/health/alive')) return new Response('', { status: 200 })
      if (url.endsWith('/health/ready')) return new Response('', { status: 200 })
      if (url.endsWith('/tasks')) return jsonResponse([])
      if (url.endsWith('/limits')) return jsonResponse({ hosts: [] })
      return jsonResponse({
        ...HEALTH_UP,
        'host-state-store': {
          store: 'postgres',
          hosts: 3,
          failures: 4,
          shared: true,
          reachable: false,
          fallback: 2,
          egress: 'eu-west-1',
        },
      })
    })

    renderWithQuery(<OverviewPage />)

    expect(await screen.findByText('Unreachable')).toBeInTheDocument()
    expect(screen.getByText(/Store unreachable — affected hosts fall back/i)).toBeInTheDocument()
  })
})
