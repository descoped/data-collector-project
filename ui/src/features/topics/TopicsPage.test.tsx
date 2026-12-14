import type * as React from 'react'
import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createQueryClient } from '@/api/queries'
import { tokenStore } from '@/auth/token-store'
import { TopicContentPanel } from './TopicContentPanel'
import { TopicsPage } from './TopicsPage'

vi.mock('@tanstack/react-router', () => ({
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

function emptyResponse(status: number): Response {
  return new Response('', { status })
}

function renderWithQuery(ui: React.ReactElement) {
  const queryClient = createQueryClient()
  return render(<QueryClientProvider client={queryClient}>{ui}</QueryClientProvider>)
}

describe('TopicsPage (FR-16, FR-31, FR-32, FR-33, FR-38, FR-48)', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    tokenStore.resetForTests('http://127.0.0.1:9995')
    tokenStore.setCredentials('http://127.0.0.1:9995', 'test-token', false)
  })

  it('shows mandatory pre-check dumped-topic warning dialog before PUT and cancels cleanly', async () => {
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) => {
      const url = new URL(String(input))
      if (url.pathname === '/check-integrity' && (!init?.method || init.method === 'GET')) {
        return Promise.resolve(jsonResponse([]))
      }
      if (url.pathname === '/check-integrity/acme-orders' && init?.method === 'PUT') {
        return Promise.resolve(emptyResponse(201))
      }
      if (url.pathname === '/check-integrity/acme-orders' && init?.method === 'GET') {
        return Promise.resolve(
          jsonResponse({
            topic: 'acme-orders',
            status: 'RUNNING',
            started: '2026-12-14T10:00:00Z',
            ended: '1970-01-01T00:00:00Z',
            checkedPositions: 12,
            averageCheckedPositionsPerSecond: 40,
            duplicatePositions: 0,
            affectedPositions: 0,
          }),
        )
      }
      return Promise.resolve(emptyResponse(404))
    })

    const user = userEvent.setup()
    renderWithQuery(<TopicsPage />)

    await screen.findByText('No integrity checks yet')

    // Invalid topic name refused client-side without dialog or PUT
    const input = screen.getByLabelText(/topic name/i)
    await user.type(input, '-bad-topic')
    await user.click(screen.getByRole('button', { name: /^check$/i }))
    expect(screen.getByRole('alert')).toHaveTextContent(/start with a letter or digit/i)
    expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument()

    // Valid topic opens mandatory FR-33 warning dialog
    await user.clear(input)
    await user.type(input, 'acme-orders')
    await user.click(screen.getByRole('button', { name: /^check$/i }))

    const dialog = await screen.findByRole('alertdialog')
    expect(dialog).toHaveTextContent(/acme-orders/)
    expect(dialog).toHaveTextContent(/dumps as files stops those files/i)

    // Cancel sends NO PUT request
    await user.click(within(dialog).getByRole('button', { name: /cancel/i }))
    await waitFor(() => {
      expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument()
    })
    const putCallsAfterCancel = fetchMock.mock.calls.filter(
      ([url, init]) => String(url).includes('/check-integrity/acme-orders') && init?.method === 'PUT',
    )
    expect(putCallsAfterCancel).toHaveLength(0)

    // Confirm sends PUT /check-integrity/acme-orders
    await user.click(screen.getByRole('button', { name: /^check$/i }))
    const dialog2 = await screen.findByRole('alertdialog')
    await user.click(within(dialog2).getByRole('button', { name: /^confirm$/i }))

    await waitFor(() => {
      const putCalls = fetchMock.mock.calls.filter(
        ([url, init]) => String(url).includes('/check-integrity/acme-orders') && init?.method === 'PUT',
      )
      expect(putCalls).toHaveLength(1)
    })
  })

  it('merges doubled check rows, normalizes 1970 ended to "Not ended", and never calls /full while RUNNING', async () => {
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) => {
      const url = new URL(String(input))
      if (url.pathname === '/check-integrity' && (!init?.method || init.method === 'GET')) {
        return Promise.resolve(
          jsonResponse([
            { topic: 'acme-orders', status: 'CLOSED' },
            { topic: 'acme-orders', status: 'RUNNING' },
          ]),
        )
      }
      if (url.pathname === '/check-integrity/acme-orders' && init?.method === 'GET') {
        return Promise.resolve(
          jsonResponse({
            topic: 'acme-orders',
            status: 'RUNNING',
            started: '2026-12-14T10:00:00Z',
            ended: '1970-01-01T00:00:00Z',
            firstPosition: 'order-1',
            currentPosition: 'order-42',
            lastPosition: 'order-99',
            checkedPositions: 42,
            averageCheckedPositionsPerSecond: 15.5,
            duplicatePositions: 0,
            affectedPositions: 0,
          }),
        )
      }
      if (url.pathname === '/check-integrity/acme-orders' && init?.method === 'DELETE') {
        return Promise.resolve(emptyResponse(200))
      }
      return Promise.resolve(emptyResponse(404))
    })

    const user = userEvent.setup()
    renderWithQuery(<TopicsPage />)

    // Topic appears ONCE in the checks table with status RUNNING
    const topicButtons = await screen.findAllByRole('button', { name: 'acme-orders' })
    expect(topicButtons).toHaveLength(1)

    // 1970 sentinel displays as "Not ended" and progress bar is shown
    expect(await screen.findByText('Not ended')).toBeInTheDocument()
    expect(screen.getByRole('progressbar', { name: /integrity check running/i })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /stop check/i })).toBeInTheDocument()

    // /full MUST NEVER be called while RUNNING
    const fullCalls = fetchMock.mock.calls.filter(([url]) => String(url).endsWith('/full'))
    expect(fullCalls).toHaveLength(0)

    // Stop check asks for confirmation naming the topic and sends DELETE
    await user.click(screen.getByRole('button', { name: /stop check/i }))
    const stopDialog = await screen.findByRole('alertdialog')
    expect(stopDialog).toHaveTextContent('acme-orders')
    await user.click(within(stopDialog).getByRole('button', { name: /^stop check$/i }))
    await waitFor(() => {
      const deleteCalls = fetchMock.mock.calls.filter(
        ([url, init]) => String(url).includes('/check-integrity/acme-orders') && init?.method === 'DELETE',
      )
      expect(deleteCalls).toHaveLength(1)
    })
  })

  it('shows "This topic\'s summary cannot be read" cleanly for topics ending in full without fetching', async () => {
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) => {
      const url = new URL(String(input))
      if (url.pathname === '/check-integrity' && (!init?.method || init.method === 'GET')) {
        return Promise.resolve(jsonResponse([]))
      }
      return Promise.resolve(emptyResponse(404))
    })

    const user = userEvent.setup()
    renderWithQuery(<TopicsPage />)

    await screen.findByText('No integrity checks yet')
    await user.type(screen.getByLabelText(/topic name/i), 'orders-full')
    await user.click(screen.getByRole('button', { name: /inspect/i }))

    expect(await screen.findByText("This topic's summary cannot be read")).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()

    const topicCalls = fetchMock.mock.calls.filter(([url]) => String(url).includes('orders-full'))
    expect(topicCalls).toHaveLength(0)
  })

  it('displays green "No duplicates" for clean CLOSED checks and fetches /full ulid rows when duplicates exist', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) => {
      const url = new URL(String(input))
      if (url.pathname === '/check-integrity' && (!init?.method || init.method === 'GET')) {
        return Promise.resolve(
          jsonResponse([
            { topic: 'acme-clean', status: 'CLOSED' },
            { topic: 'acme-dups', status: 'CLOSED' },
          ]),
        )
      }
      if (url.pathname === '/check-integrity/acme-clean') {
        return Promise.resolve(
          jsonResponse({
            topic: 'acme-clean',
            status: 'CLOSED',
            started: '2026-12-14T10:00:00Z',
            ended: '2026-12-14T10:00:05Z',
            checkedPositions: 100,
            averageCheckedPositionsPerSecond: 20,
            duplicatePositions: 0,
            affectedPositions: 0,
          }),
        )
      }
      if (url.pathname === '/check-integrity/acme-clean/full') {
        return Promise.resolve(
          jsonResponse({
            topic: 'acme-clean',
            status: 'CLOSED',
            duplicates: [],
          }),
        )
      }
      if (url.pathname === '/check-integrity/acme-dups') {
        return Promise.resolve(
          jsonResponse({
            topic: 'acme-dups',
            status: 'CLOSED',
            started: '2026-12-14T10:00:00Z',
            ended: '2026-12-14T10:00:08Z',
            checkedPositions: 50,
            averageCheckedPositionsPerSecond: 10,
            duplicatePositions: 1,
            affectedPositions: 2,
          }),
        )
      }
      if (url.pathname === '/check-integrity/acme-dups/full') {
        return Promise.resolve(
          jsonResponse({
            topic: 'acme-dups',
            status: 'CLOSED',
            duplicatePositions: 1,
            affectedPositions: 2,
            duplicates: [
              {
                position: 'order-1007',
                duplicateCount: 2,
                ulid: ['0196a1b2-0001-7000-8000-000000000001', '0196a1b2-0002-7000-8000-000000000002'],
              },
            ],
          }),
        )
      }
      return Promise.resolve(emptyResponse(404))
    })

    const user = userEvent.setup()
    renderWithQuery(<TopicsPage />)

    // First topic (acme-clean) shows green No duplicates badge
    expect(await screen.findByText('No duplicates')).toBeInTheDocument()

    // Select acme-dups to see duplicate verdict and /full message IDs (ulid)
    await user.click(screen.getByRole('button', { name: 'acme-dups' }))

    expect(await screen.findByText('order-1007')).toBeInTheDocument()
    expect(screen.getByText('0196a1b2-0001-7000-8000-000000000001')).toBeInTheDocument()
    expect(screen.getByText('0196a1b2-0002-7000-8000-000000000002')).toBeInTheDocument()
  })

  it('shows distinct messages for start 400/409 refusals and summary 404 vs 400', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) => {
      const url = new URL(String(input))
      if (url.pathname === '/check-integrity' && init?.method === 'GET') {
        return Promise.resolve(jsonResponse([]))
      }
      if (url.pathname === '/check-integrity/rejected-topic' && init?.method === 'PUT') {
        return Promise.resolve(emptyResponse(400))
      }
      if (url.pathname === '/check-integrity/busy-topic' && init?.method === 'PUT') {
        return Promise.resolve(emptyResponse(409))
      }
      if (url.pathname === '/check-integrity/missing-disk' && init?.method === 'GET') {
        return Promise.resolve(emptyResponse(404))
      }
      if (url.pathname === '/check-integrity/never-checked' && init?.method === 'GET') {
        return Promise.resolve(emptyResponse(400))
      }
      return Promise.resolve(emptyResponse(404))
    })

    const user = userEvent.setup()
    renderWithQuery(<TopicsPage />)

    await screen.findByText('No integrity checks yet')

    // Start 400 refusal
    const input = screen.getByLabelText(/topic name/i)
    await user.type(input, 'rejected-topic')
    await user.click(screen.getByRole('button', { name: /^check$/i }))
    const dialog400 = await screen.findByRole('alertdialog')
    await user.click(within(dialog400).getByRole('button', { name: /^confirm$/i }))
    expect(await screen.findByText(/server rejected the topic name/i)).toBeInTheDocument()

    // Start 409 refusal
    await user.clear(input)
    await user.type(input, 'busy-topic')
    await user.click(screen.getByRole('button', { name: /^check$/i }))
    const dialog = await screen.findByRole('alertdialog')
    await user.click(within(dialog).getByRole('button', { name: /^confirm$/i }))
    expect(await screen.findByText(/already running, or a task or recovery/i)).toBeInTheDocument()

    // Summary 404
    await user.clear(input)
    await user.type(input, 'missing-disk')
    await user.click(screen.getByRole('button', { name: /inspect/i }))
    expect(await screen.findByText('Summary not found on disk')).toBeInTheDocument()

    // Summary 400
    await user.clear(input)
    await user.type(input, 'never-checked')
    await user.click(screen.getByRole('button', { name: /inspect/i }))
    expect(await screen.findByText('No check for this topic')).toBeInTheDocument()
  })

  it('handles Recovery 400 empty state, confirmation naming both topics, and 409 target-exists error', async () => {
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) => {
      const url = new URL(String(input))
      if (url.pathname === '/check-integrity' && init?.method === 'GET') {
        return Promise.resolve(jsonResponse([{ topic: 'acme-dups', status: 'CLOSED' }]))
      }
      if (url.pathname === '/check-integrity/acme-dups' && init?.method === 'GET') {
        return Promise.resolve(
          jsonResponse({
            topic: 'acme-dups',
            status: 'CLOSED',
            duplicatePositions: 3,
            affectedPositions: 6,
            checkedPositions: 100,
          }),
        )
      }
      if (url.pathname === '/check-integrity/acme-dups/full' && init?.method === 'GET') {
        return Promise.resolve(jsonResponse({ topic: 'acme-dups', status: 'CLOSED', duplicates: [] }))
      }
      if (url.pathname === '/recovery' && init?.method === 'GET') {
        return Promise.resolve(jsonResponse(['acme-dups']))
      }
      if (url.pathname === '/recovery/acme-dups' && init?.method === 'GET') {
        return Promise.resolve(emptyResponse(400))
      }
      if (url.pathname === '/recovery/acme-dups' && init?.method === 'PUT') {
        return Promise.resolve(emptyResponse(409))
      }
      return Promise.resolve(emptyResponse(404))
    })

    const user = userEvent.setup()
    renderWithQuery(<TopicsPage />)

    // Switch to Recovery tab
    await user.click(screen.getByRole('tab', { name: /recovery/i }))

    // 400 shows exact empty message
    expect(
      await screen.findByText('No recovery has run on this topic since the server started'),
    ).toBeInTheDocument()

    const targetInput = screen.getByLabelText(/new target topic name/i)
    const recoverBtn = screen.getByRole('button', { name: /^recover$/i })
    expect(recoverBtn).toBeDisabled()

    // Same topic name as source keeps button disabled
    await user.type(targetInput, 'acme-dups')
    expect(screen.getByRole('alert')).toHaveTextContent(/different from the source topic/i)
    expect(recoverBtn).toBeDisabled()

    // Valid new target enables Recover and opens confirmation naming both topics
    await user.clear(targetInput)
    await user.type(targetInput, 'acme-dups-clean')
    await waitFor(() => {
      expect(recoverBtn).toBeEnabled()
    })

    await user.click(recoverBtn)
    const dialog = await screen.findByRole('alertdialog')
    expect(dialog).toHaveTextContent('acme-dups')
    expect(dialog).toHaveTextContent('acme-dups-clean')

    await user.click(within(dialog).getByRole('button', { name: /confirm recovery/i }))

    await waitFor(() => {
      const putCalls = fetchMock.mock.calls.filter(
        ([url, init]) =>
          String(url).includes('/recovery/acme-dups?toTopic=acme-dups-clean') && init?.method === 'PUT',
      )
      expect(putCalls).toHaveLength(1)
    })

    // 409 displays plain target-exists message
    expect(await screen.findByText(/target topic already holds messages/i)).toBeInTheDocument()
  })

  it('shows live recovery metrics, normalizes 1970 sentinels, and supports stopping recovery', async () => {
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) => {
      const url = new URL(String(input))
      if (url.pathname === '/check-integrity' && init?.method === 'GET') {
        return Promise.resolve(jsonResponse([]))
      }
      if (url.pathname === '/recovery' && init?.method === 'GET') {
        return Promise.resolve(jsonResponse(['acme-orders']))
      }
      if (url.pathname === '/recovery/acme-orders' && init?.method === 'GET') {
        return Promise.resolve(
          jsonResponse({
            status: 'RUNNING',
            started: '2026-12-14T10:00:00Z',
            ended: '1970-01-01T00:00:00Z',
            startPosition: 'pos-1',
            currentPosition: 'pos-25',
            lastPosition: 'pos-90',
            sourceTopic: 'acme-orders',
            targetTopic: 'acme-orders-v2',
            bufferedPositions: 4,
            copiedPositions: 25,
            averageCopiedPositionsPerSecond: 12.5,
            postCheckFromTimestamp: '1970-01-01T00:00:00Z',
            postCheckCheckedPositions: 0,
          }),
        )
      }
      if (url.pathname === '/recovery/acme-orders' && init?.method === 'DELETE') {
        return Promise.resolve(emptyResponse(200))
      }
      return Promise.resolve(emptyResponse(404))
    })

    const user = userEvent.setup()
    renderWithQuery(<TopicsPage />)

    await user.click(screen.getByRole('tab', { name: /recovery/i }))

    expect(await screen.findByText('acme-orders-v2')).toBeInTheDocument()
    expect(screen.getByText('25')).toBeInTheDocument()
    expect(screen.getByText('Not ended')).toBeInTheDocument()
    expect(screen.getByText('Not run')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: /stop recovery/i }))
    const dialog = await screen.findByRole('alertdialog')
    expect(dialog).toHaveTextContent('acme-orders')
    await user.click(within(dialog).getByRole('button', { name: /^stop recovery$/i }))

    await waitFor(() => {
      const deleteCalls = fetchMock.mock.calls.filter(
        ([url, init]) => String(url).includes('/recovery/acme-orders') && init?.method === 'DELETE',
      )
      expect(deleteCalls).toHaveLength(1)
    })
  })

  it('shows Topic content absent state, handles 404 probe cleanly, and renders Locked or plain-text entries when adapter responds', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) => {
      const url = new URL(String(input))
      if (url.pathname === '/check-integrity' && init?.method === 'GET') {
        return Promise.resolve(jsonResponse([]))
      }
      return Promise.resolve(emptyResponse(404))
    })

    const user = userEvent.setup()
    renderWithQuery(<TopicsPage />)

    await user.click(screen.getByRole('tab', { name: /topic content/i }))

    expect(
      await screen.findByText('Topic browsing is not yet exposed by this server'),
    ).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /open dry run in editor/i })).toHaveAttribute(
      'href',
      '/ui/editor',
    )

    await user.type(screen.getByLabelText(/topic name/i), 'acme-orders')
    await user.click(screen.getByRole('button', { name: /browse topic/i }))
    expect(await screen.findByText(/returned 404/i)).toBeInTheDocument()
  })

  it('renders Locked state and plain-text entries (never HTML) through TopicContentPanel adapter', async () => {
    const user = userEvent.setup()

    const { unmount } = render(
      <TopicContentPanel
        adapter={{
          readTopic: async (topic) => ({
            status: 'ready',
            page: { topic, locked: true, entries: [] },
          }),
        }}
      />,
    )

    await user.type(screen.getByLabelText(/topic name/i), 'encrypted-orders')
    await user.click(screen.getByRole('button', { name: /browse topic/i }))
    expect(await screen.findByText('Locked')).toBeInTheDocument()
    expect(screen.getByText(/topic is encrypted/i)).toBeInTheDocument()
    unmount()

    render(
      <TopicContentPanel
        adapter={{
          readTopic: async (topic) => ({
            status: 'ready',
            page: {
              topic,
              locked: false,
              entries: [
                {
                  position: 'order-1',
                  manifest: { status: 200 },
                  parts: [
                    {
                      key: 'order',
                      contentType: 'text/html',
                      size: 30,
                      text: '<script>window.__xss=1</script>',
                    },
                  ],
                },
              ],
            },
          }),
        }}
      />,
    )

    await user.type(screen.getByLabelText(/topic name/i), 'acme-orders')
    await user.click(screen.getByRole('button', { name: /browse topic/i }))
    expect(await screen.findByText('Position order-1')).toBeInTheDocument()
    expect(screen.getByText('<script>window.__xss=1</script>')).toBeInTheDocument()
  })
})
