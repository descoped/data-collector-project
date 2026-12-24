import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { tokenStore } from '@/auth/token-store'
import { ACME_GALLERY } from '@/generated/acme-gallery'
import { sessionStore } from '@/lib/session-store'
import { outlineOf } from '@/lib/outline'
import { outlineAnswer, PAGED } from '@/test-support'
import { StartTaskPanel } from './StartTaskPanel'

vi.mock('@tanstack/react-router', () => ({
  Link: ({
    children,
    to,
    params,
    ...rest
  }: {
    children: React.ReactNode
    to: string
    params?: Record<string, string>
    [key: string]: unknown
  }) => {
    const href = params?.taskId ? to.replace('$taskId', params.taskId) : to
    return (
      <a href={href} {...rest}>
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

const slowSpec = ACME_GALLERY.find((e) => e.id === 'acme-slow')!.text
const recrawlSpec = ACME_GALLERY.find((e) => e.id === 'acme-site-recrawl')!.text

const slowOutline = outlineOf(
  outlineAnswer({
    id: 'AcmeOrdersFrom',
    topic: 'acme-orders-from',
    parameters: [{ name: 'first', type: 'integer', default: 1 }],
    functions: [PAGED],
  }),
)
const recrawlOutline = outlineOf(
  outlineAnswer({ parameters: [{ name: 'run', default: '2' }], functions: [{ id: 'site', kind: 'crawl' }] }),
)

describe('StartTaskPanel (FR-08, FR-09, FR-10, FR-26, FR-27)', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    sessionStore.clearAll()
    tokenStore.resetForTests('http://127.0.0.1:9995')
    tokenStore.setCredentials('http://127.0.0.1:9995', 'test-token', false)
  })

  it('renders parameter fields, hides previous for non-crawl, shows previous for crawl, and shows resumeNotice', () => {
    const { rerender } = render(
      <StartTaskPanel
        text={slowSpec}
        parsed={slowOutline}
        resumeNotice="This run resumes where the last one ended"
      />,
    )

    expect(screen.getByLabelText('first')).toHaveValue('1')
    expect(screen.getByText('This run resumes where the last one ended')).toBeInTheDocument()
    expect(screen.getByText('Paged feed')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Full collection' })).toHaveAttribute('aria-pressed', 'true')
    expect(screen.queryByLabelText(/Compare with earlier crawl/i)).not.toBeInTheDocument()

    rerender(
      <StartTaskPanel text={recrawlSpec} parsed={recrawlOutline} />,
    )
    expect(screen.getByLabelText('run')).toHaveValue('2')
    expect(screen.getByText('Web crawl')).toBeInTheDocument()
    expect(screen.getByLabelText(/Compare with earlier crawl/i)).toBeInTheDocument()
  })

  it('switches cleanly between Full collection and Test run (limit) modes with presets', async () => {
    const user = userEvent.setup()
    render(<StartTaskPanel text={slowSpec} parsed={slowOutline} />)

    const fullBtn = screen.getByRole('button', { name: 'Full collection' })
    const testBtn = screen.getByRole('button', { name: 'Test run (limit)' })
    const limitInput = screen.getByLabelText(/Limit/i)

    expect(fullBtn).toHaveAttribute('aria-pressed', 'true')
    expect(limitInput).toHaveValue('')
    expect(screen.getByText(/Will run as full collection/i)).toBeInTheDocument()

    await user.click(testBtn)
    expect(testBtn).toHaveAttribute('aria-pressed', 'true')
    expect(limitInput).toHaveValue('20')
    expect(screen.getByText(/Will run as test run \(limit 20 entries\)/i)).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '50' }))
    expect(limitInput).toHaveValue('50')

    await user.click(fullBtn)
    expect(fullBtn).toHaveAttribute('aria-pressed', 'true')
    expect(limitInput).toHaveValue('')
    expect(screen.getByText(/Will run as full collection/i)).toBeInTheDocument()
  })

  it('refuses limit 0 and negative read-ahead client-side without calling fetch (FR-08)', async () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch')
    const user = userEvent.setup()

    render(<StartTaskPanel text={slowSpec} parsed={slowOutline} />)

    await user.type(screen.getByLabelText(/Limit/i), '0')
    await user.click(screen.getByRole('button', { name: /Start task/i }))

    expect(await screen.findByRole('alert')).toHaveTextContent(/Limit must be a whole number of 1 or more/i)
    expect(fetchSpy).not.toHaveBeenCalled()

    await user.clear(screen.getByLabelText(/Limit/i))
    await user.type(screen.getByLabelText(/Read-ahead/i), '-1')
    await user.click(screen.getByRole('button', { name: /Start task/i }))

    expect(await screen.findByRole('alert')).toHaveTextContent(/Read-ahead must be a whole number of 0 or more/i)
    expect(fetchSpy).not.toHaveBeenCalled()
  })

  it('finds the task the Location names, and records its run in sessionStore (FR-09)', async () => {
    const taskId = '11111111-2222-3333-4444-555555555555'
    let putCalled = false

    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url
      const method = init?.method ?? 'GET'
      if (method === 'PUT' && url.includes('/tasks')) {
        putCalled = true
        expect(url).toContain('limit=5')
        expect(url).toContain('first=1')
        return new Response('', { status: 201, headers: { Location: `/tasks/${taskId}` } })
      }
      if (url.includes('/tasks')) {
        return jsonResponse(
          putCalled
            ? [{ 'task-id': 'another-task', 'specification-id': 'AcmeOrdersFrom', description: 'Another' }, { 'task-id': taskId, 'specification-id': 'AcmeOrdersFrom', description: 'Slow' }]
            : [],
        )
      }
      if (url.includes('/health')) {
        return jsonResponse({ status: 'UP', application: {}, 'worker-history': [] })
      }
      return jsonResponse({})
    })

    const user = userEvent.setup()
    render(
      <StartTaskPanel
        text={slowSpec}
        parsed={slowOutline}
        findTimeoutMs={500}
        findPollIntervalMs={10}
      />,
    )

    await user.type(screen.getByLabelText(/Limit/i), '5')
    await user.click(screen.getByRole('button', { name: /Start task/i }))

    expect(await screen.findByText(`Task ID: ${taskId}`)).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /Open task detail/i })).toHaveAttribute(
      'href',
      `/tasks/${taskId}`,
    )
    expect(sessionStore.getRecordedRun(taskId)?.specificationId).toBe('AcmeOrdersFrom')
  })

  it('surfaces immediate FAILED starts and fast COMPLETED tasks from worker-history, plus timeout fallback (FR-09)', async () => {
    const nowIso = new Date().toISOString()

    // 1. Immediate FAILED
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url
      if (init?.method === 'PUT' && url.includes('/tasks')) {
        return new Response('', { status: 201, headers: { Location: '/tasks/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa' } })
      }
      if (url.includes('/tasks')) return jsonResponse([])
      return jsonResponse({
        status: 'UP',
        application: {},
        'worker-history': [
          {
            status: 'FAILED',
            'worker-id': 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
            specificationId: 'AcmeOrdersFrom',
            name: 'Failed run',
            started: nowIso,
            'failure-cause': 'Credential acme-client-secret is not bound to origin.',
          },
        ],
      })
    })

    const user = userEvent.setup()
    const { unmount } = render(
      <StartTaskPanel
        text={slowSpec}
        parsed={slowOutline}
        findTimeoutMs={200}
        findPollIntervalMs={10}
      />,
    )

    await user.click(screen.getByRole('button', { name: /Start task/i }))
    expect(await screen.findByText('Failed to start')).toBeInTheDocument()
    expect(screen.getByText(/Credential acme-client-secret is not bound/i)).toBeInTheDocument()
    unmount()

    // 2. Timeout -> "Started, but not found; check History"
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url
      if (init?.method === 'PUT' && url.includes('/tasks')) return new Response('', { status: 201, headers: { Location: '/tasks/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa' } })
      if (url.includes('/tasks')) return jsonResponse([])
      return jsonResponse({ status: 'UP', application: {}, 'worker-history': [] })
    })

    render(
      <StartTaskPanel
        text={slowSpec}
        parsed={slowOutline}
        findTimeoutMs={40}
        findPollIntervalMs={10}
      />,
    )

    await user.click(screen.getByRole('button', { name: /Start task/i }))
    expect(await screen.findByText('Started, but not found; check History')).toBeInTheDocument()
  })

  it('explains 400 diagnostics, 400 bad setting, 409 conflict, and 413 body limit plainly (FR-10)', async () => {
    const onDiagnostics = vi.fn()
    const onFocusProblems = vi.fn()
    const user = userEvent.setup()

    // 400 diagnostics
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url
      if (init?.method === 'PUT' && url.includes('/tasks')) {
        return jsonResponse(
          {
            diagnostics: [
              {
                severity: 'ERROR',
                code: 'spec.missing-uses',
                address: null,
                field: null,
                range: null,
                line: 2,
                column: 3,
                message: 'Missing uses line.',
              },
            ],
          },
          400,
        )
      }
      return jsonResponse([])
    })

    const { rerender } = render(
      <StartTaskPanel
        text={slowSpec}
        parsed={slowOutline}
        onDiagnosticsFromStart={onDiagnostics}
        onFocusProblems={onFocusProblems}
      />,
    )

    await user.click(screen.getByRole('button', { name: /Start task/i }))
    expect(await screen.findByRole('alert')).toHaveTextContent(/specification has errors/i)
    expect(onDiagnostics).toHaveBeenCalledTimes(1)
    await user.click(screen.getByRole('button', { name: /Jump to problems/i }))
    expect(onFocusProblems).toHaveBeenCalledTimes(1)

    // 400 bad setting highlighting field
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url
      if (init?.method === 'PUT' && url.includes('/tasks')) {
        return jsonResponse({ message: 'read-ahead must not exceed 100' }, 400)
      }
      return jsonResponse([])
    })

    await user.click(screen.getByRole('button', { name: /Start task/i }))
    expect(await screen.findByRole('alert')).toHaveTextContent('read-ahead must not exceed 100')
    await waitFor(() => {
      expect(screen.getByLabelText(/Read-ahead/i)).toHaveAttribute('aria-invalid', 'true')
    })

    // 409 conflict
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url
      if (init?.method === 'PUT' && url.includes('/tasks')) {
        return new Response('', { status: 409 })
      }
      return jsonResponse([])
    })

    await user.click(screen.getByRole('button', { name: /Start task/i }))
    expect(await screen.findByRole('alert')).toHaveTextContent('A running task already uses this topic.')
    expect(screen.getByRole('link', { name: /Open running tasks/i })).toHaveAttribute('href', '/tasks')

    // 413 payload too large
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url
      if (init?.method === 'PUT' && url.includes('/tasks')) {
        return jsonResponse({ message: 'Payload exceeds 16 MiB' }, 413)
      }
      return jsonResponse([])
    })

    rerender(<StartTaskPanel text={slowSpec} parsed={slowOutline} />)
    await user.click(screen.getByRole('button', { name: /Start task/i }))
    expect(await screen.findByRole('alert')).toHaveTextContent(/16 MiB limit/i)
  })
})
