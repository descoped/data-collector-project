import type * as React from 'react'
import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createQueryClient } from '@/api/queries'
import { tokenStore } from '@/auth/token-store'
import { sessionStore } from '@/lib/session-store'
import { DemoPage } from './DemoPage'
import { demoProgressStore } from './demo-steps'

const mockNavigate = vi.fn()

vi.mock('@tanstack/react-router', () => ({
  useNavigate: () => mockNavigate,
  Link: ({
    to,
    children,
    ...rest
  }: {
    to: string
    children: React.ReactNode
    [key: string]: unknown
  }) => (
    <a href={`/ui${to === '/' ? '' : to}`} {...rest}>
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

function renderWithQuery(ui: React.ReactElement) {
  const queryClient = createQueryClient()
  return render(<QueryClientProvider client={queryClient}>{ui}</QueryClientProvider>)
}

describe('DemoPage (FR-39)', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    mockNavigate.mockReset()
    sessionStore.clearAll()
    demoProgressStore.reset()
    window.localStorage.clear()
    window.sessionStorage.clear()
    tokenStore.resetForTests('http://127.0.0.1:9995')
    tokenStore.setCredentials('http://127.0.0.1:9995', 'test-token', false)
  })

  it('renders all 10 steps, detects server UP, and loads acme-orders & planted mistake into editor', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation((input) => {
      const url = new URL(String(input))
      if (url.pathname === '/health') {
        return Promise.resolve(
          jsonResponse({
            status: 'UP',
            application: { status: 'UP', host: 'localhost', port: 9990, since: '', now: '', uptime: '5m' },
            'worker-history': [],
            modules: [{ moduleName: 'dc', groupId: 'io.descoped.dc', artifactId: 'dc', version: '1.0' }],
          }),
        )
      }
      if (url.pathname === '/health/alive' || url.pathname === '/health/ready') {
        return Promise.resolve(new Response('', { status: 200 }))
      }
      if (url.pathname === '/tasks') {
        return Promise.resolve(jsonResponse([]))
      }
      if (url.pathname === '/limits') {
        return Promise.resolve(jsonResponse({ hosts: [] }))
      }
      if (url.pathname === '/check-integrity') {
        return Promise.resolve(jsonResponse([]))
      }
      return Promise.resolve(new Response('', { status: 404 }))
    })

    const user = userEvent.setup()
    renderWithQuery(<DemoPage />)

    const list = screen.getByRole('list', { name: /acme demo steps/i })
    const items = within(list).getAllByRole('listitem')
    expect(items).toHaveLength(10)

    // Step 1 automatically detected once UP + alive + ready
    await waitFor(() => {
      expect(within(items[0]!).getByText('Done (detected)')).toBeInTheDocument()
    })

    // Step 2: Load acme-orders in editor populates sessionStore and navigates to /editor
    await user.click(within(items[1]!).getByRole('button', { name: /load acme-orders in editor/i }))
    expect(sessionStore.getEditorDraft().label).toBe('acme-orders')
    expect(sessionStore.getEditorDraft().text).toContain('specification AcmeOrders')
    expect(sessionStore.getEditorDraft().savedAnswers.length).toBeGreaterThan(0)
    expect(mockNavigate).toHaveBeenCalledWith({ to: '/editor' })

    // Step 2 now auto-detects as Done
    await waitFor(() => {
      expect(within(items[1]!).getByText('Done (detected)')).toBeInTheDocument()
    })

    // Step 3: Load planted mistake removes the `uses` line
    await user.click(
      within(items[2]!).getByRole('button', { name: /load planted mistake in editor/i }),
    )
    expect(sessionStore.getEditorDraft().label).toBe('acme-orders (planted mistake)')
    expect(sessionStore.getEditorDraft().text).toContain('specification AcmeOrders')
    expect(sessionStore.getEditorDraft().text).not.toMatch(/^\s*uses\s+/m)
    expect(within(items[2]!).getByText('In progress')).toBeInTheDocument()

    // Manual checkoff updates progress without writing to browser storage
    await user.click(within(items[2]!).getByRole('button', { name: /mark done/i }))
    expect(within(items[2]!).getByText('Done')).toBeInTheDocument()
    expect(window.localStorage.length).toBe(0)
    expect(window.sessionStorage.length).toBe(0)
  })

  it('automatically detects steps 6, 7, 8, 9, and 10 from live tasks, history, limits, and integrity queries', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation((input) => {
      const url = new URL(String(input))
      if (url.pathname === '/health') {
        return Promise.resolve(
          jsonResponse({
            status: 'UP',
            application: { status: 'UP', host: 'localhost', port: 9990, since: '', now: '', uptime: '10m' },
            'worker-history': [
              {
                status: 'COMPLETED',
                specificationId: 'AcmeOrders',
                name: 'Collect the orders',
                'request-info': { 'request-count': 3 },
                'content-stream': { 'published-position-count': 5 },
              },
              {
                status: 'CANCELED',
                specificationId: 'AcmeOrdersFrom',
                name: 'Slow orders',
              },
              {
                status: 'COMPLETED',
                specificationId: 'AcmeOrdersFrom',
                name: 'Slow orders',
              },
              {
                status: 'COMPLETED',
                specificationId: 'AcmeOrdersLimits',
                name: 'Limited orders',
              },
              {
                status: 'COMPLETED',
                specificationId: 'AcmeReports',
                name: 'Reports',
              },
            ],
            modules: [{ moduleName: 'dc', groupId: 'io.descoped.dc', artifactId: 'dc', version: '1.0' }],
          }),
        )
      }
      if (url.pathname === '/health/alive' || url.pathname === '/health/ready') {
        return Promise.resolve(new Response('', { status: 200 }))
      }
      if (url.pathname === '/tasks') {
        return Promise.resolve(jsonResponse([]))
      }
      if (url.pathname === '/limits') {
        return Promise.resolve(
          jsonResponse({
            hosts: [
              {
                host: 'api.example.com',
                limit: 4,
                inFlight: 0,
                waiting: 0,
                spacingMillis: 100,
                pauseMillis: 0,
                block: null,
                tasks: 0,
                tasksEnded: 4,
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
          }),
        )
      }
      if (url.pathname === '/check-integrity') {
        return Promise.resolve(jsonResponse([{ topic: 'acme-orders', status: 'CLOSED' }]))
      }
      return Promise.resolve(new Response('', { status: 404 }))
    })

    renderWithQuery(<DemoPage />)

    const list = screen.getByRole('list', { name: /acme demo steps/i })
    const items = within(list).getAllByRole('listitem')

    await waitFor(() => {
      expect(within(items[0]!).getByText('Done (detected)')).toBeInTheDocument()
      expect(within(items[1]!).getByText('Done (detected)')).toBeInTheDocument()
      expect(within(items[5]!).getByText('Done (detected)')).toBeInTheDocument()
      expect(within(items[6]!).getByText('Done (detected)')).toBeInTheDocument()
      expect(within(items[7]!).getByText('Done (detected)')).toBeInTheDocument()
      expect(within(items[8]!).getByText('Done (detected)')).toBeInTheDocument()
      expect(within(items[9]!).getByText('Done (detected)')).toBeInTheDocument()
    })

    const progressbar = screen.getByRole('progressbar', { name: /acme demo progress/i })
    expect(progressbar).toHaveAttribute('aria-valuenow', '7')
  })

  it('keeps step 9 in progress while a 451 host block is active', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation((input) => {
      const url = new URL(String(input))
      if (url.pathname === '/health') {
        return Promise.resolve(
          jsonResponse({
            status: 'UP',
            application: { status: 'UP', host: 'localhost', port: 9990, since: '', now: '', uptime: '2m' },
            'worker-history': [
              { status: 'COMPLETED', specificationId: 'AcmeOrdersLimits', name: 'Limits' },
              { status: 'COMPLETED', specificationId: 'AcmeReports', name: 'Reports' },
            ],
            modules: [],
          }),
        )
      }
      if (url.pathname === '/health/alive' || url.pathname === '/health/ready') {
        return Promise.resolve(new Response('', { status: 200 }))
      }
      if (url.pathname === '/tasks' || url.pathname === '/check-integrity') {
        return Promise.resolve(jsonResponse([]))
      }
      if (url.pathname === '/limits') {
        return Promise.resolve(
          jsonResponse({
            hosts: [
              {
                host: 'api.example.com',
                limit: 4,
                inFlight: 0,
                waiting: 0,
                spacingMillis: 0,
                pauseMillis: 0,
                block: { why: 'BLOCKED', endsInMillis: 30000, count: 1 },
                tasks: 0,
                tasksEnded: 2,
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
          }),
        )
      }
      return Promise.resolve(new Response('', { status: 404 }))
    })

    renderWithQuery(<DemoPage />)
    const items = within(screen.getByRole('list', { name: /acme demo steps/i })).getAllByRole('listitem')

    await waitFor(() => {
      expect(within(items[8]!).getByText('In progress')).toBeInTheDocument()
      expect(within(items[8]!).getByText(/451 host block is active/i)).toBeInTheDocument()
    })
  })

  it('shows server unreachable error panel when /health fails', async () => {
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('Failed to fetch'))

    renderWithQuery(<DemoPage />)

    expect(await screen.findByText('Server not reachable')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /retry/i })).toBeInTheDocument()
  })
})
