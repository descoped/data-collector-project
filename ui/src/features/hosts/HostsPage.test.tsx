import * as React from 'react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { HostLimitStatus, RunningTask } from '@/api/types'
import { tokenStore } from '@/auth/token-store'
import { HostsPage } from './HostsPage'

vi.mock('@tanstack/react-router', () => ({
  Link: ({ to, children, ...props }: { to: string; children: React.ReactNode }) => (
    <a href={to} {...props}>
      {children}
    </a>
  ),
}))

function createTestQueryClient() {
  return new QueryClient({
    defaultOptions: {
      queries: {
        retry: false,
        gcTime: 0,
      },
    },
  })
}

function renderHostsPage() {
  const client = createTestQueryClient()
  return render(
    <QueryClientProvider client={client}>
      <HostsPage />
    </QueryClientProvider>,
  )
}

function makeHost(overrides: Partial<HostLimitStatus> = {}): HostLimitStatus {
  return {
    host: 'acme.example.com',
    limit: 4,
    inFlight: 2,
    waiting: 1,
    spacingMillis: 250,
    pauseMillis: 0,
    block: null,
    tasks: 1,
    tasksEnded: 0,
    ceiling: null,
    stored: false,
    share: null,
    instances: 1,
    fallback: false,
    shared: false,
    egress: null,
    storeRead: null,
    budgets: [],
    ...overrides,
  }
}

function jsonResponse(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

describe('HostsPage (FR-14, FR-15, FR-28, FR-48)', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    tokenStore.resetForTests('http://127.0.0.1:9995')
    tokenStore.setCredentials('http://127.0.0.1:9995', 'test-token', false)
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('shows empty state with Editor and Tasks links when no hosts are tracked', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input)
      if (url.includes('/tasks')) return jsonResponse([])
      if (url.includes('/limits')) return jsonResponse({ hosts: [] })
      return jsonResponse({}, 404)
    })

    renderHostsPage()

    expect(await screen.findByText('No hosts tracked yet')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /open the workbench/i })).toHaveAttribute('href', '/author')
    expect(screen.getByRole('link', { name: /view tasks/i })).toHaveAttribute('href', '/tasks')
  })

  it('shows error state when GET /limits fails', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input)
      if (url.includes('/tasks')) return jsonResponse([])
      if (url.includes('/limits')) return jsonResponse({ message: 'Host limiter unavailable' }, 500)
      return jsonResponse({}, 404)
    })

    renderHostsPage()

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Could not load host limits')
    expect(alert).toHaveTextContent('Host limiter unavailable')
  })

  it('polls /limits every 1s when a task is running and every 5s when idle', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: false })
    let runningTasks: RunningTask[] = [
      {
        'task-id': '11111111-1111-4111-8111-111111111111',
        'specification-id': 'acme-reports',
        description: 'Acme reports',
      },
    ]
    let limitsCalls = 0

    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input)
      if (url.includes('/tasks')) return jsonResponse(runningTasks)
      if (url.includes('/limits')) {
        limitsCalls += 1
        return jsonResponse({ hosts: [makeHost()] })
      }
      return jsonResponse({}, 404)
    })

    renderHostsPage()

    await act(async () => {
      await vi.advanceTimersByTimeAsync(50)
    })
    expect(screen.getByText('Polling 1s (1 running)')).toBeInTheDocument()
    const callsAfterMount = limitsCalls

    // Advance 1s -> should poll /limits again while task is running
    await act(async () => {
      await vi.advanceTimersByTimeAsync(1_050)
    })
    expect(limitsCalls).toBeGreaterThan(callsAfterMount)

    // Switch to idle (no tasks running) and advance past tasks poll (3s)
    runningTasks = []
    await act(async () => {
      await vi.advanceTimersByTimeAsync(3_100)
    })
    expect(screen.getByText('Polling 5s (idle)')).toBeInTheDocument()

    const callsWhenIdle = limitsCalls
    // Advancing 1.5s when idle should NOT trigger another /limits poll
    await act(async () => {
      await vi.advanceTimersByTimeAsync(1_500)
    })
    expect(limitsCalls).toBe(callsWhenIdle)

    // Advancing another 4s (total > 5s) SHOULD trigger the idle /limits poll
    await act(async () => {
      await vi.advanceTimersByTimeAsync(4_000)
    })
    expect(limitsCalls).toBeGreaterThan(callsWhenIdle)
  })

  it('renders host caps, budgets, live 250ms pause countdown, and block badge with reason and count', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: false })
    vi.setSystemTime(new Date('2026-12-14T10:00:00.000Z'))

    const host = makeHost({
      host: 'reports.acme.example',
      limit: 4,
      inFlight: 2,
      waiting: 3,
      spacingMillis: 500,
      pauseMillis: 3_000,
      ceiling: 2,
      tasks: 2,
      tasksEnded: 1,
      stored: true,
      block: {
        why: 'BLOCKED',
        endsInMillis: 30_000,
        count: 2,
      },
      budgets: [
        {
          window: '1m',
          fixed: false,
          units: 100,
          spent: 85,
          left: 15,
          renewsInMillis: 18_000,
          sourceLeft: 14,
          heldForMillis: 5_000,
          allotment: null,
          store: null,
        },
      ],
    })

    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input)
      if (url.includes('/tasks')) return jsonResponse([])
      if (url.includes('/limits')) return jsonResponse({ hosts: [host] })
      return jsonResponse({}, 404)
    })

    renderHostsPage()

    await act(async () => {
      await vi.advanceTimersByTimeAsync(50)
    })

    expect(screen.getByRole('heading', { name: 'reports.acme.example' })).toBeInTheDocument()
    expect(screen.getByText('Stored')).toBeInTheDocument()
    expect(screen.getByText('500 ms')).toBeInTheDocument()
    expect(screen.getByText('1 ended')).toBeInTheDocument()
    expect(screen.getByText(/Paused 3\.0s/)).toBeInTheDocument()
    expect(screen.getByText(/BLOCKED · 30s/)).toBeInTheDocument()
    expect(screen.getByText('2 blocks')).toBeInTheDocument()
    expect(screen.getByRole('progressbar', { name: /Budget 1m utilization/i })).toHaveAttribute(
      'aria-valuenow',
      '85',
    )
    expect(screen.getByText(/85% \(high\)/)).toBeInTheDocument()
    expect(screen.getByText(/Held 5\.0s/)).toBeInTheDocument()

    // Advance 750ms (3 ticks of 250ms) and verify client-side countdown decrements
    await act(async () => {
      await vi.advanceTimersByTimeAsync(750)
    })
    expect(screen.getByText(/Paused 2\.3s/)).toBeInTheDocument()
    expect(screen.getByText(/Held 4\.3s/)).toBeInTheDocument()
  })

  it('renders shared-store section with "One request at a time" fallback, storeRead warning, allotments and store counts', async () => {
    const sharedHost = makeHost({
      host: 'shared.acme.example',
      shared: true,
      instances: 3,
      share: 1,
      fallback: true,
      egress: 'eu-north-1',
      storeRead: false,
      budgets: [
        {
          window: '1h',
          fixed: true,
          units: 1000,
          spent: 400,
          left: 600,
          renewsInMillis: 120_000,
          sourceLeft: 590,
          heldForMillis: null,
          allotment: {
            granted: 120,
            spent: 45,
            left: 75,
            renewedAgoMillis: 4_000,
            expiresInMillis: 26_000,
          },
          store: {
            counted: 355,
            ended: 20,
            others: 2,
            othersGranted: 240,
            unallotted: 265,
          },
        },
      ],
    })

    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input)
      if (url.includes('/tasks')) return jsonResponse([])
      if (url.includes('/limits')) return jsonResponse({ hosts: [sharedHost] })
      return jsonResponse({}, 404)
    })

    renderHostsPage()

    expect(await screen.findByText('shared.acme.example')).toBeInTheDocument()
    expect(screen.getByText('One request at a time')).toBeInTheDocument()
    expect(screen.getByText('Store unreadable')).toBeInTheDocument()
    expect(screen.getByText('eu-north-1')).toBeInTheDocument()
    expect(screen.getByText('Instance allotments')).toBeInTheDocument()
    expect(screen.getByText('Shared store counts')).toBeInTheDocument()
    expect(screen.getByText('120')).toBeInTheDocument()
    expect(screen.getByText('265')).toBeInTheDocument()
  })

  it('confirms Clear block naming the host, reloads on 200, and disables Clear when no block or hold is active', async () => {
    const user = userEvent.setup()
    let currentHosts: HostLimitStatus[] = [
      makeHost({
        host: 'blocked.acme.example',
        block: { why: 'REFUSED', endsInMillis: 45_000, count: 1 },
      }),
      makeHost({
        host: 'open.acme.example',
        block: null,
      }),
    ]

    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = String(input)
      const method = (init?.method ?? 'GET').toUpperCase()
      if (url.includes('/tasks')) return jsonResponse([])
      if (method === 'DELETE' && url.includes('/limits/blocked.acme.example')) {
        const cleared = makeHost({ host: 'blocked.acme.example', block: null })
        currentHosts = [cleared, currentHosts[1]!]
        return jsonResponse(cleared, 200)
      }
      if (url.includes('/limits')) return jsonResponse({ hosts: currentHosts })
      return jsonResponse({}, 404)
    })

    renderHostsPage()

    expect(await screen.findByRole('heading', { name: 'blocked.acme.example' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Clear block for open.acme.example' })).toBeDisabled()

    const clearBtn = screen.getByRole('button', { name: 'Clear block for blocked.acme.example' })
    expect(clearBtn).toBeEnabled()
    await user.click(clearBtn)

    // Dialog names the target host explicitly (FR-48)
    const dialog = await screen.findByRole('alertdialog')
    expect(within(dialog).getByText(/Clear block for blocked\.acme\.example/i)).toBeInTheDocument()

    // Cancel sends no DELETE
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }))
    expect(fetchSpy.mock.calls.some(([, init]) => init?.method === 'DELETE')).toBe(false)

    // Confirm sends DELETE and reloads cleared host
    await user.click(clearBtn)
    const dialogAgain = await screen.findByRole('alertdialog')
    await user.click(within(dialogAgain).getByRole('button', { name: 'Clear block' }))

    await waitFor(() => {
      expect(screen.getByText(/Cleared block and holds for blocked\.acme\.example/i)).toBeInTheDocument()
    })
    expect(screen.queryByText(/REFUSED/)).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Clear block for blocked.acme.example' })).toBeDisabled()
  })

  it('shows plain messages on 409 and 404 when clearing a block or hold', async () => {
    const heldHost = makeHost({
      host: 'held.acme.example',
      budgets: [
        {
          window: '1m',
          fixed: false,
          units: 10,
          spent: 10,
          left: 0,
          renewsInMillis: 30_000,
          sourceLeft: 0,
          heldForMillis: 15_000,
          allotment: null,
          store: null,
        },
      ],
    })

    let deleteStatus = 409
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = String(input)
      const method = (init?.method ?? 'GET').toUpperCase()
      if (url.includes('/tasks')) return jsonResponse([])
      if (method === 'DELETE' && url.includes('/limits/held.acme.example')) {
        return jsonResponse({ message: 'server text' }, deleteStatus)
      }
      if (url.includes('/limits')) return jsonResponse({ hosts: [heldHost] })
      return jsonResponse({}, 404)
    })

    renderHostsPage()

    const clearHoldBtn = await screen.findByRole('button', { name: 'Clear hold for held.acme.example' })
    expect(clearHoldBtn).toBeEnabled()

    // 409 case
    fireEvent.click(clearHoldBtn)
    const dialog409 = await screen.findByRole('alertdialog')
    fireEvent.click(within(dialog409).getByRole('button', { name: 'Clear hold' }))
    expect(await screen.findByText('No block or hold is active for this host')).toBeInTheDocument()

    // 404 case
    deleteStatus = 404
    fireEvent.click(clearHoldBtn)
    const dialog404 = await screen.findByRole('alertdialog')
    fireEvent.click(within(dialog404).getByRole('button', { name: 'Clear hold' }))
    expect(await screen.findByText('dc has no state for this host')).toBeInTheDocument()
  })
})
