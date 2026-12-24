import type { ReactNode } from 'react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render } from '@testing-library/react'
import { vi } from 'vitest'
import type { OutlineResponse } from '@/api/types'

/** What a test's stand-in for the server answers a request with. */
export type Answer = Response | ((request: { url: URL; method: string; body: string; headers: Headers }) => Response)

export function json(body: unknown, status = 200, headers: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json', ...headers } })
}

/** The outline the server gives of a text, from the parts a test is about. */
export function outlineAnswer({
  functions = [],
  parameters = [],
  ...rest
}: Partial<Omit<OutlineResponse, 'functions' | 'parameters'>> & {
  functions?: (Partial<OutlineResponse['functions'][number]> & Pick<OutlineResponse['functions'][number], 'id' | 'kind'>)[]
  parameters?: Partial<OutlineResponse['parameters'][number]>[]
}): OutlineResponse {
  return {
    complete: true,
    id: 'Test',
    name: 'test',
    topic: 'test',
    uses: [{ feature: 'api', version: '1' }],
    ...rest,
    parameters: parameters.map((parameter) => ({ name: 'p', type: 'string', default: '', line: 1, ...parameter })),
    functions: functions.map((fn) => ({
      connector: null,
      parameters: [],
      paging: null,
      carries: false,
      'items-file': false,
      process: false,
      line: 1,
      ...fn,
    })),
  }
}

/** The outline of a feed that pages by `page`, from 1. */
export const PAGED: OutlineResponse['functions'][number] = {
  ...outlineAnswer({ functions: [{ id: 'orders', kind: 'feed' }] }).functions[0]!,
  paging: { name: 'page', type: 'integer', default: 1 },
}

export interface Sent {
  method: string
  path: string
  search: URLSearchParams
  body: string
  headers: Headers
}

/**
 * Stands in for the server: answers each request by its method and path (`'GET /topics'`), the longest route that
 * the path starts with, and keeps what was sent. A request no route answers is a 404 with a message, as the server's.
 */
export function serve(routes: Record<string, Answer>): Sent[] {
  const sent: Sent[] = []
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = new URL(typeof input === 'string' ? input : input instanceof URL ? input.href : input.url)
      const method = (init?.method ?? 'GET').toUpperCase()
      const body = typeof init?.body === 'string' ? init.body : ''
      const headers = new Headers(init?.headers)
      sent.push({ method, path: url.pathname, search: url.searchParams, body, headers })
      const key = Object.keys(routes)
        .filter((route) => {
          const [routeMethod, routePath] = route.split(' ')
          return routeMethod === method && (url.pathname === routePath || url.pathname.startsWith(`${routePath}/`))
        })
        .sort((a, b) => b.length - a.length)[0]
      const answer = key ? routes[key] : undefined
      if (!answer) return json({ message: 'not found' }, 404)
      return typeof answer === 'function' ? answer({ url, method, body, headers }) : answer.clone()
    }),
  )
  return sent
}

export function renderWithQuery(ui: ReactNode) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false, gcTime: 0 } } })
  return render(<QueryClientProvider client={client}>{ui}</QueryClientProvider>)
}
