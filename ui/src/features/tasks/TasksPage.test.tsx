import type { ReactNode } from 'react'
import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createQueryClient } from '@/api/queries'
import { tokenStore } from '@/auth/token-store'
import { sessionStore } from '@/lib/session-store'
import { TasksPage } from './TasksPage'

const mockNavigate = vi.fn()

vi.mock('@tanstack/react-router', () => ({
  useNavigate: () => mockNavigate,
  Link: ({
    to,
    params,
    children,
    className,
  }: {
    to: string
    params?: Record<string, string>
    children: ReactNode
    className?: string
  }) => {
    const href = params?.taskId ? to.replace('$taskId', params.taskId) : to
    return (
      <a href={href} className={className}>
        {children}
      </a>
    )
  },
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

describe('TasksPage (FR-03, FR-05, FR-06, FR-27, FR-37, FR-48)', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    mockNavigate.mockReset()
    sessionStore.clearAll()
    tokenStore.resetForTests('http://127.0.0.1:9995')
    tokenStore.setCredentials('http://127.0.0.1:9995', 'test-token', false)
  })

  it('shows loading state initially', () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(() => new Promise(() => {}))

    renderWithQuery(<TasksPage />)

    expect(screen.getByText('Loading tasks')).toBeInTheDocument()
  })

  it('shows empty running tasks CTA and restart history message when idle', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input)
      if (url.endsWith('/tasks')) return jsonResponse([])
      return jsonResponse({ status: 'UP', application: {}, 'worker-history': [] })
    })

    renderWithQuery(<TasksPage />)

    expect(await screen.findByText('No task is running')).toBeInTheDocument()
    const startLinks = screen.getAllByRole('link', { name: /Start a task/i })
    expect(startLinks.length).toBeGreaterThanOrEqual(1)
    expect(startLinks[0]).toHaveAttribute('href', '/author')
    expect(screen.getByText('The server retains history only until it restarts.')).toBeInTheDocument()
  })

  it('shows error panels when server is unreachable', async () => {
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('Failed to fetch'))

    renderWithQuery(<TasksPage />)

    expect(await screen.findByText('Could not load running tasks')).toBeInTheDocument()
    expect(screen.getByText('Could not load task history')).toBeInTheDocument()
  })

  it('joins /tasks with /health worker-<id> and computes live duration from started ISO timestamp', async () => {
    const taskId = '11111111-2222-4333-8444-555555555555'
    const twoMinutesAgo = new Date(Date.now() - 125_000).toISOString()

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
          name: 'Acme Slow Feed',
          started: twoMinutesAgo,
          duration: 'STATIC-SERVER-TEXT',
        },
        'worker-history': [],
      })
    })

    renderWithQuery(<TasksPage />)

    expect(await screen.findByText('acme-slow')).toBeInTheDocument()
    expect(screen.getByText('Acme Slow Feed')).toBeInTheDocument()
    expect(screen.queryByText('STATIC-SERVER-TEXT')).not.toBeInTheDocument()
    expect(screen.getByText(/2m \d+s/)).toBeInTheDocument()
  })

  it('confirms stop with task name/id, cancels without calling DELETE, and confirms to call DELETE', async () => {
    const taskId = 'aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee'
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = String(input)
      if (init?.method === 'DELETE' && url.includes(`/tasks/${taskId}`)) {
        return new Response('', { status: 200 })
      }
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
          name: 'Acme Slow Feed',
          started: new Date().toISOString(),
        },
        'worker-history': [],
      })
    })

    const user = userEvent.setup()
    renderWithQuery(<TasksPage />)

    const stopBtn = await screen.findByRole('button', { name: /^Stop$/i })
    await user.click(stopBtn)

    const dialog = await screen.findByRole('alertdialog')
    expect(dialog).toHaveTextContent('acme-slow')
    expect(dialog).toHaveTextContent(taskId)

    // Cancel sends no DELETE
    await user.click(within(dialog).getByRole('button', { name: /Cancel/i }))
    expect(fetchSpy.mock.calls.some(([, init]) => init?.method === 'DELETE')).toBe(false)

    // Open again and confirm
    await user.click(screen.getByRole('button', { name: /^Stop$/i }))
    const dialog2 = await screen.findByRole('alertdialog')
    await user.click(within(dialog2).getByRole('button', { name: /Stop task/i }))

    await waitFor(() => {
      expect(fetchSpy.mock.calls.some(([url, init]) => String(url).includes(`/tasks/${taskId}`) && init?.method === 'DELETE')).toBe(true)
    })
  })

  it('refuses non-UUID task id client-side before sending DELETE /tasks/{id}', async () => {
    const badId = 'not-a-valid-uuid'
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input)
      if (url.endsWith('/tasks')) {
        return jsonResponse([
          {
            'task-id': badId,
            'specification-id': 'acme-bad-id',
            description: 'Bad ID',
          },
        ])
      }
      return jsonResponse({ status: 'UP', application: {}, 'worker-history': [] })
    })

    const user = userEvent.setup()
    renderWithQuery(<TasksPage />)

    await user.click(await screen.findByRole('button', { name: /^Stop$/i }))
    const dialog = await screen.findByRole('alertdialog')
    await user.click(within(dialog).getByRole('button', { name: /Stop task/i }))

    expect(await within(dialog).findByRole('alert')).toHaveTextContent('The task id is not a valid UUID.')
    expect(fetchSpy.mock.calls.some(([, init]) => init?.method === 'DELETE')).toBe(false)
  })

  it('shows "This task is no longer running" when DELETE /tasks/{id} returns 400', async () => {
    const taskId = '12345678-1234-4123-8123-123456789abc'
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = String(input)
      if (init?.method === 'DELETE') {
        return new Response('', { status: 400 })
      }
      if (url.endsWith('/tasks')) {
        return jsonResponse([
          {
            'task-id': taskId,
            'specification-id': 'acme-orders',
            description: 'Orders',
          },
        ])
      }
      return jsonResponse({ status: 'UP', application: {}, 'worker-history': [] })
    })

    const user = userEvent.setup()
    renderWithQuery(<TasksPage />)

    await user.click(await screen.findByRole('button', { name: /^Stop$/i }))
    const dialog = await screen.findByRole('alertdialog')
    await user.click(within(dialog).getByRole('button', { name: /Stop task/i }))

    expect(await within(dialog).findByRole('alert')).toHaveTextContent('This task is no longer running')
  })

  it('expands FAILED history row with monospace failure-cause, collapsed thread-dump, and plain-text escaping', async () => {
    const failedId = '99999999-9999-4999-8999-999999999999'
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input)
      if (url.endsWith('/tasks')) return jsonResponse([])
      return jsonResponse({
        status: 'UP',
        application: {},
        'worker-history': [
          {
            status: 'FAILED',
            'worker-id': failedId,
            specificationId: 'acme-orders-oauth',
            name: 'Acme OAuth',
            started: '2026-12-14T00:00:00Z',
            ended: '2026-12-14T00:00:05Z',
            'failure-cause': 'Unbound credential <script>window.__xss=1</script>',
            'thread-dump': {
              'thread-group-count': 1,
              'thread-count': 1,
              threads: { main: [{ name: 'worker-1', state: 'RUNNABLE' }] },
            },
          },
        ],
      })
    })

    const user = userEvent.setup()
    renderWithQuery(<TasksPage />)

    expect(await screen.findByText('acme-orders-oauth')).toBeInTheDocument()
    // Failure cause hidden until expanded
    expect(screen.queryByText(/Unbound credential/)).not.toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: /Expand failure details for acme-orders-oauth/i }))

    // Failure cause visible as plain text
    expect(screen.getByText('Unbound credential <script>window.__xss=1</script>')).toBeInTheDocument()
    // Thread dump starts collapsed
    const dumpBtn = screen.getByRole('button', { name: /Show thread dump/i })
    expect(dumpBtn).toHaveAttribute('aria-expanded', 'false')
    expect(screen.queryByText(/"worker-1"/)).not.toBeInTheDocument()

    // Expand thread dump
    await user.click(dumpBtn)
    expect(screen.getByRole('button', { name: /Hide thread dump/i })).toHaveAttribute('aria-expanded', 'true')
    expect(screen.getByText(/"worker-1"/)).toBeInTheDocument()
  })

  it('handles Run again when recorded in sessionStore and when lost after page reload', async () => {
    const recordedId = '11111111-1111-4111-8111-111111111111'
    const lostId = '22222222-2222-4222-8222-222222222222'

    sessionStore.recordRun({
      taskId: recordedId,
      specificationId: 'acme-slow',
      specificationText: 'specification acme-slow {}',
      settings: { limit: 10, parameters: { since: '2026-01-01' } },
      startedAtMs: Date.now() - 5_000,
    })

    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input)
      if (url.endsWith('/tasks')) return jsonResponse([])
      return jsonResponse({
        status: 'UP',
        application: {},
        'worker-history': [
          {
            status: 'CANCELED',
            'worker-id': recordedId,
            specificationId: 'acme-slow',
            name: 'Acme Slow',
            started: '2026-12-14T00:00:00Z',
            ended: '2026-12-14T00:00:10Z',
          },
          {
            status: 'COMPLETED',
            'worker-id': lostId,
            specificationId: 'acme-orders',
            name: 'Acme Orders',
            started: '2026-12-14T00:00:00Z',
            ended: '2026-12-14T00:00:01Z',
          },
        ],
      })
    })

    const user = userEvent.setup()
    renderWithQuery(<TasksPage />)

    const runAgainButtons = await screen.findAllByRole('button', { name: /Run again/i })
    expect(runAgainButtons).toHaveLength(2)

    // First row (acme-slow) is enabled
    expect(runAgainButtons[0]).toBeEnabled()
    // Second row (acme-orders) was lost on reload -> disabled + visible explanation
    expect(runAgainButtons[1]).toBeDisabled()
    expect(screen.getByText(/lost on page reload/i)).toBeInTheDocument()

    await user.click(runAgainButtons[0]!)
    const draft = sessionStore.getEditorDraft()
    expect(draft.text).toBe('specification acme-slow {}')
    expect(draft.settings).toEqual({ limit: 10, parameters: { since: '2026-01-01' } })
    expect(draft.resumeNotice).toBe('This run resumes where the last one ended')
    expect(mockNavigate).toHaveBeenCalledWith({ to: '/author' })
  })

  it('caps history table at 25 newest-first ended tasks', async () => {
    const thirtyHistoryItems = Array.from({ length: 30 }, (_, index) => ({
      status: 'COMPLETED',
      'worker-id': `00000000-0000-4000-8000-${String(index + 1).padStart(12, '0')}`,
      specificationId: `spec-${String(index + 1).padStart(2, '0')}`,
      name: `Spec ${index + 1}`,
      started: '2026-12-14T00:00:00Z',
      ended: '2026-12-14T00:00:02Z',
    }))

    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input)
      if (url.endsWith('/tasks')) return jsonResponse([])
      return jsonResponse({ status: 'UP', application: {}, 'worker-history': thirtyHistoryItems })
    })

    renderWithQuery(<TasksPage />)

    expect(await screen.findByText('spec-01')).toBeInTheDocument()
    expect(screen.getByText('spec-25')).toBeInTheDocument()
    expect(screen.queryByText('spec-26')).not.toBeInTheDocument()
    expect(screen.getByText(/Showing 25 newest-first ended tasks/i)).toBeInTheDocument()
  })
})
