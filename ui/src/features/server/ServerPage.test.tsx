import type { ReactNode } from 'react'
import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createQueryClient } from '@/api/queries'
import { tokenStore } from '@/auth/token-store'
import { ServerPage } from './ServerPage'
import { extractBoundCredentials } from './credential-bindings'

vi.mock('@tanstack/react-router', () => ({
  Link: ({ to, children, ...props }: { to: string; children: ReactNode }) => (
    <a href={to} {...props}>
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

const BASE_HEALTH = {
  status: 'UP',
  application: {
    status: 'UP',
    host: '127.0.0.1',
    port: 9990,
    since: '2026-12-14T00:00:00Z',
    now: '2026-12-14T00:30:00Z',
    uptime: '30m',
  },
  'worker-history': [],
  'host-state-store': {
    store: 'postgres',
    hosts: 4,
    failures: 2,
    shared: true,
    reachable: false,
    fallback: 1,
    egress: 'eu-north-1',
  },
  modules: [
    {
      moduleName: 'io.descoped.dc.core',
      groupId: 'io.descoped.dc',
      artifactId: 'data-collector-core',
      version: '2.0.0-SNAPSHOT',
    },
    {
      moduleName: 'io.descoped.dc.server',
      groupId: 'io.descoped.dc',
      artifactId: 'data-collector-server',
      version: '2.0.0-SNAPSHOT',
    },
  ],
}

describe('extractBoundCredentials (FR-35)', () => {
  it('extracts only credential names from origins and issuers keys', () => {
    const result = extractBoundCredentials({
      'data.collector.credentials.acme-client-secret.origins': '****',
      'data.collector.credentials.acme-client-secret.issuers': '****',
      'data.collector.credentials.partner-api.origins': '****',
      'data.collector.credentials.acme-client-secret.secret': 'SHOULD-NEVER-MATCH',
      'data.collector.server.port': '****',
    })

    expect(result).toEqual([
      { name: 'acme-client-secret', hasOriginsKey: true, hasIssuersKey: true },
      { name: 'partner-api', hasOriginsKey: true, hasIssuersKey: false },
    ])
  })
})

describe('ServerPage (FR-29, FR-34, FR-35, FR-45)', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    tokenStore.resetForTests('http://127.0.0.1:9995')
    tokenStore.setCredentials('http://127.0.0.1:9995', 'test-token', false)
  })

  it('shows loading state before health resolves', () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(() => new Promise(() => {}))

    renderWithQuery(<ServerPage />)

    expect(screen.getByText('Loading server health')).toBeInTheDocument()
  })

  it('shows error state when server is unreachable', async () => {
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('Failed to fetch'))

    renderWithQuery(<ServerPage />)

    expect(await screen.findByRole('alert')).toHaveTextContent('Server not reachable')
  })

  it('renders unreachable host-state store card with red error styling AND explicit text label', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input)
      if (url.includes('config=true')) {
        return jsonResponse({ ...BASE_HEALTH, configuration: {} })
      }
      return jsonResponse(BASE_HEALTH)
    })

    renderWithQuery(<ServerPage />)

    const storeCard = await screen.findByTestId('host-state-store-card')
    expect(storeCard).toHaveAttribute('data-reachable', 'false')
    expect(storeCard.className).toMatch(/border-red-700/)
    expect(screen.getByText('Unreachable')).toBeInTheDocument()
    expect(screen.getByRole('alert')).toHaveTextContent(/Host state store is unreachable/i)
    expect(screen.getByText('postgres')).toBeInTheDocument()
    expect(screen.getByText('eu-north-1')).toBeInTheDocument()
  })

  it('filters modules table by search text and supports clearing filter', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input)
      if (url.includes('config=true')) {
        return jsonResponse({ ...BASE_HEALTH, configuration: {} })
      }
      return jsonResponse(BASE_HEALTH)
    })

    const user = userEvent.setup()
    renderWithQuery(<ServerPage />)

    expect(await screen.findByText('data-collector-core')).toBeInTheDocument()
    expect(screen.getByText('data-collector-server')).toBeInTheDocument()

    const filterInput = screen.getByLabelText('Filter modules')
    await user.type(filterInput, 'server')

    expect(screen.queryByText('data-collector-core')).not.toBeInTheDocument()
    expect(screen.getByText('data-collector-server')).toBeInTheDocument()

    await user.clear(filterInput)
    await user.type(filterInput, 'nonexistent-module')
    expect(screen.getByText('No matching modules')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: /Clear filter/i }))
    expect(screen.getByText('data-collector-core')).toBeInTheDocument()
  })

  it('extracts credential binding names, masks all config values as ****, and loads deep health tabs on demand', async () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input)
      if (url.includes('config=true')) {
        return jsonResponse({
          ...BASE_HEALTH,
          configuration: {
            'data.collector.credentials.acme-client-secret.origins': 'EVEN-IF-RAW-LEAKED',
            'data.collector.credentials.acme-client-secret.issuers': '****',
            'data.collector.server.token': 'TOP-SECRET-VALUE',
          },
        })
      }
      if (url.includes('contexts=true')) {
        return jsonResponse({
          ...BASE_HEALTH,
          contexts: [
            {
              contextPath: '/tasks',
              allowedMethods: ['GET', 'PUT', 'DELETE'],
              controller: 'io.descoped.dc.server.task.TaskController',
            },
          ],
        })
      }
      if (url.includes('runtime=true')) {
        return jsonResponse({
          ...BASE_HEALTH,
          runtime: {
            availableProcessors: 8,
            freeMemoryInMegaBytes: 256,
            totalMemoryInMegaBytes: 512,
            maxMemoryInMegaBytes: 1024,
          },
        })
      }
      if (url.includes('threads=true')) {
        return jsonResponse({
          ...BASE_HEALTH,
          'thread-info': {
            'thread-group-count': 1,
            'thread-count': 1,
            threads: {
              'dc-workers': [
                {
                  id: 42,
                  name: 'worker-pool-1',
                  state: 'RUNNABLE',
                  priority: 5,
                  type: 'Daemon',
                  stackTrace: ['io.descoped.dc.Engine.run(Engine.java:99)', '<script>alert(1)</script>'],
                },
              ],
            },
          },
        })
      }
      return jsonResponse(BASE_HEALTH)
    })

    const user = userEvent.setup()
    renderWithQuery(<ServerPage />)

    // Bound credential name extracted, origins/missing states "The server does not provide this"
    expect(await screen.findByText('acme-client-secret')).toBeInTheDocument()
    expect(screen.getAllByText(/The server does not provide this/i).length).toBeGreaterThanOrEqual(2)

    // Config tab renders keys with **** and NEVER renders raw values
    expect(screen.getByText('data.collector.server.token')).toBeInTheDocument()
    expect(screen.getAllByText('****').length).toBeGreaterThanOrEqual(3)
    expect(screen.queryByText('TOP-SECRET-VALUE')).not.toBeInTheDocument()
    expect(screen.queryByText('EVEN-IF-RAW-LEAKED')).not.toBeInTheDocument()

    // Contexts, runtime, threads NOT fetched yet (on-demand)
    expect(fetchSpy.mock.calls.some(([u]) => String(u).includes('contexts=true'))).toBe(false)
    expect(fetchSpy.mock.calls.some(([u]) => String(u).includes('runtime=true'))).toBe(false)
    expect(fetchSpy.mock.calls.some(([u]) => String(u).includes('threads=true'))).toBe(false)

    // Open Contexts tab
    await user.click(screen.getByRole('tab', { name: 'Contexts' }))
    expect(await screen.findByText('io.descoped.dc.server.task.TaskController')).toBeInTheDocument()

    // Open Runtime tab
    await user.click(screen.getByRole('tab', { name: 'Runtime' }))
    expect(await screen.findByText('256 MiB')).toBeInTheDocument()
    expect(screen.getByText('1,024 MiB')).toBeInTheDocument()

    // Open Threads tab
    await user.click(screen.getByRole('tab', { name: 'Threads' }))
    expect(await screen.findByText('dc-workers')).toBeInTheDocument()
    expect(screen.getByText('worker-pool-1')).toBeInTheDocument()

    // Stack trace starts collapsed
    expect(screen.queryByText(/Engine\.java:99/)).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: /Stack trace \(2\)/i }))

    await waitFor(() => {
      expect(screen.getByText(/Engine\.java:99/)).toBeInTheDocument()
      expect(screen.getByText(/<script>alert\(1\)<\/script>/)).toBeInTheDocument()
    })
  })

  it('displays "Not countable" when host-state store reports hosts: -1', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = String(input)
      if (url.includes('config=true')) {
        return jsonResponse({ ...BASE_HEALTH, configuration: {} })
      }
      return jsonResponse({
        ...BASE_HEALTH,
        'host-state-store': {
          store: 'local',
          hosts: -1,
          failures: 0,
          shared: false,
          reachable: true,
          fallback: 0,
          egress: '',
        },
      })
    })

    renderWithQuery(<ServerPage />)

    expect(await screen.findByText('Not countable')).toBeInTheDocument()
    expect(screen.getByText('Yes (reachable)')).toBeInTheDocument()
  })
})
