import * as React from 'react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { tokenStore } from '@/auth/token-store'
import { MetricsPage } from './MetricsPage'

vi.mock('@tanstack/react-router', () => ({
  Link: ({ to, children, ...props }: { to: string; children: React.ReactNode }) => (
    <a href={to} {...props}>
      {children}
    </a>
  ),
}))

function renderMetricsPage() {
  const client = new QueryClient({
    defaultOptions: {
      queries: {
        retry: false,
        gcTime: 0,
      },
    },
  })
  return render(
    <QueryClientProvider client={client}>
      <MetricsPage />
    </QueryClientProvider>,
  )
}

const IDLE_PROMETHEUS = `
# HELP dc_parallel_entry Items whose steps started
# TYPE dc_parallel_entry counter
dc_parallel_entry_total 0.0
# HELP jvm_threads_current Current thread count of a JVM
# TYPE jvm_threads_current gauge
jvm_threads_current 24.0
`

const ACTIVE_PROMETHEUS = `
# TYPE dc_worker_started counter
dc_worker_started_total{specification="acme-orders"} 2
# TYPE dc_worker_finished counter
dc_worker_finished_total{specification="acme-orders",status="COMPLETED"} 1
# TYPE dc_client_request_started counter
dc_client_request_started_total{location="https://acme.example"} 24
# TYPE dc_client_request_completed counter
dc_client_request_completed_total{location="https://acme.example",statusCode="200",emptyResponse="false"} 22
dc_client_request_completed_total{location="https://acme.example",statusCode="429",emptyResponse="false"} 2
# TYPE dc_client_request_retry counter
dc_client_request_retry_total{location="https://acme.example"} 2
# TYPE dc_client_request_failure counter
dc_client_request_failure_total{location="https://acme.example"} 0
# TYPE dc_client_request_duration histogram
dc_client_request_duration_bucket{location="https://acme.example",le="0.025"} 10
dc_client_request_duration_bucket{location="https://acme.example",le="0.05"} 20
dc_client_request_duration_bucket{location="https://acme.example",le="0.1"} 24
dc_client_request_duration_bucket{location="https://acme.example",le="+Inf"} 24
dc_client_request_duration_sum{location="https://acme.example"} 0.85
dc_client_request_duration_count{location="https://acme.example"} 24
# TYPE dc_pagination_page counter
dc_pagination_page_total{node="orders-feed"} 6
# TYPE dc_parallel_entry counter
dc_parallel_entry_total 60
# TYPE dc_content_stream_pagination_entry_publish_position_count counter
dc_content_stream_pagination_entry_publish_position_count_total{topic="acme-orders"} 60
# TYPE dc_content_stream_pagination_page_publish_count counter
dc_content_stream_pagination_page_publish_count_total{topic="acme-orders"} 8
# TYPE dc_content_stream_buffer_pagination_entry_count counter
dc_content_stream_buffer_pagination_entry_count_total{topic="acme-orders"} 60
# TYPE dc_content_stream_buffer_entry_document_count counter
dc_content_stream_buffer_entry_document_count_total{topic="acme-orders"} 60
# TYPE dc_content_stream_pagination_entry_publish_position_duration histogram
dc_content_stream_pagination_entry_publish_position_duration_bucket{topic="acme-orders",le="0.01"} 50
dc_content_stream_pagination_entry_publish_position_duration_bucket{topic="acme-orders",le="0.05"} 60
dc_content_stream_pagination_entry_publish_position_duration_bucket{topic="acme-orders",le="+Inf"} 60
dc_content_stream_pagination_entry_publish_position_duration_sum{topic="acme-orders"} 0.3
dc_content_stream_pagination_entry_publish_position_duration_count{topic="acme-orders"} 60
# TYPE dc_content_stream_pagination_page_publish_duration histogram
dc_content_stream_pagination_page_publish_duration_bucket{topic="acme-orders",le="0.01"} 6
dc_content_stream_pagination_page_publish_duration_bucket{topic="acme-orders",le="0.05"} 8
dc_content_stream_pagination_page_publish_duration_bucket{topic="acme-orders",le="+Inf"} 8
dc_content_stream_pagination_page_publish_duration_sum{topic="acme-orders"} 0.08
dc_content_stream_pagination_page_publish_duration_count{topic="acme-orders"} 8
# TYPE dc_host_limit gauge
dc_host_limit{host="acme.example"} 4
dc_host_limit{host="partner.example"} 2
# TYPE dc_host_in_flight gauge
dc_host_in_flight{host="acme.example"} 2
dc_host_in_flight{host="partner.example"} 1
# TYPE dc_host_spacing_seconds gauge
dc_host_spacing_seconds{host="acme.example"} 0.25
dc_host_spacing_seconds{host="partner.example"} 0.5
# TYPE dc_host_pause counter
dc_host_pause_total{host="acme.example"} 1
# TYPE dc_host_block counter
dc_host_block_total{host="partner.example"} 1
# TYPE dc_host_limit_cut counter
dc_host_limit_cut_total{host="acme.example"} 1
# TYPE dc_host_budget_units gauge
dc_host_budget_units{host="acme.example",window="1m"} 100
# TYPE dc_host_budget_left gauge
dc_host_budget_left{host="acme.example",window="1m"} 76
# TYPE dc_host_units_spent counter
dc_host_units_spent_total{host="acme.example",window="1m"} 24
`

describe('MetricsPage (FR-30)', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    tokenStore.resetForTests('http://127.0.0.1:9995')
    tokenStore.setCredentials('http://127.0.0.1:9995', 'test-token', false)
  })

  it('shows "No data yet. Start a task." with link to /editor when no dc activity exists', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      new Response(IDLE_PROMETHEUS, {
        status: 200,
        headers: { 'Content-Type': 'text/plain; version=0.0.4' },
      }),
    )

    renderMetricsPage()

    expect(await screen.findByText('No data yet. Start a task.')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /open editor/i })).toHaveAttribute('href', '/editor')
  })

  it('shows error panel when /metrics fails', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      new Response(JSON.stringify({ message: 'Metrics endpoint failed' }), {
        status: 500,
        headers: { 'Content-Type': 'application/json' },
      }),
    )

    renderMetricsPage()

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Could not load metrics')
    expect(alert).toHaveTextContent('Metrics endpoint failed')
  })

  it('renders all five metric sections, accessible SVG charts, tabular fallback, and host switcher', async () => {
    const user = userEvent.setup()
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      new Response(ACTIVE_PROMETHEUS, {
        status: 200,
        headers: { 'Content-Type': 'text/plain; version=0.0.4' },
      }),
    )

    renderMetricsPage()

    expect(await screen.findByRole('heading', { name: 'Worker tasks started and finished' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Request rate' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Request duration percentiles' })).toBeInTheDocument()
    expect(screen.getByText('HTTP 200: 22')).toBeInTheDocument()
    expect(screen.getByText('HTTP 429: 2')).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Pages and items throughput' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Content stream publish rate' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Position write duration percentiles' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Page write duration percentiles' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Limit & in-flight (acme.example)' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Host budget units' })).toBeInTheDocument()

    // Accessible SVG charts present with role="img"
    const charts = screen.getAllByRole('img')
    expect(charts.length).toBeGreaterThanOrEqual(8)

    // Toggle tabular fallback on the first chart
    const showValueButtons = screen.getAllByRole('button', { name: /show values/i })
    await user.click(showValueButtons[0]!)
    expect(screen.getByRole('button', { name: /hide values/i })).toBeInTheDocument()

    // Switch host selector to partner.example
    const hostSelect = screen.getByLabelText('Select host for chart')
    await user.selectOptions(hostSelect, 'partner.example')
    expect(screen.getByRole('heading', { name: 'Limit & in-flight (partner.example)' })).toBeInTheDocument()
  })
})
