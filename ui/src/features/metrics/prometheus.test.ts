import { describe, expect, it } from 'vitest'
import {
  appendMetricsSample,
  createEmptyMetricsBuffer,
  METRICS_MAX_SAMPLES,
  METRICS_WINDOW_MS,
} from './metrics-buffer'
import {
  computeCounterRate,
  computeHistogramQuantile,
  computeHistogramQuantiles,
  getHistogram,
  groupMetricByLabel,
  hasDcMetricsActivity,
  parsePrometheusText,
  sumMetric,
} from './prometheus'

describe('prometheus parser & math (FR-30)', () => {
  it('parses HELP, TYPE, escaped labels, scientific notation, and +Inf buckets', () => {
    const raw = `
# HELP dc_client_request_completed Completed requests
# TYPE dc_client_request_completed counter
dc_client_request_completed_total{location="https://acme.example",statusCode="200",emptyResponse="false"} 12
dc_client_request_completed_total{location="https://acme.example/\\"quoted\\"",statusCode="429",emptyResponse="false"} 2e0
# TYPE dc_client_request_duration histogram
dc_client_request_duration_bucket{location="https://acme.example",le="0.05"} 5
dc_client_request_duration_bucket{location="https://acme.example",le="0.1"} 9
dc_client_request_duration_bucket{location="https://acme.example",le="+Inf"} 10
dc_client_request_duration_sum{location="https://acme.example"} 0.72
dc_client_request_duration_count{location="https://acme.example"} 10
`
    const parsed = parsePrometheusText(raw)
    expect(parsed.families.get('dc_client_request_completed')?.type).toBe('counter')
    expect(parsed.families.get('dc_client_request_completed')?.help).toBe('Completed requests')
    expect(sumMetric(parsed, 'dc_client_request_completed_total')).toBe(14)
    expect(groupMetricByLabel(parsed, 'dc_client_request_completed_total', 'statusCode')).toEqual({
      '200': 12,
      '429': 2,
    })

    const samples = parsed.samplesByName.get('dc_client_request_completed_total') ?? []
    expect(samples[1]?.labels.location).toBe('https://acme.example/"quoted"')

    const hist = getHistogram(parsed, 'dc_client_request_duration')
    expect(hist.count).toBe(10)
    expect(hist.sum).toBeCloseTo(0.72, 6)
    expect(hist.buckets).toEqual([
      { le: 0.05, count: 5 },
      { le: 0.1, count: 9 },
      { le: Number.POSITIVE_INFINITY, count: 10 },
    ])
  })

  it('computes counter rates and handles counter resets cleanly', () => {
    expect(computeCounterRate(10, 20, 2)).toBeCloseTo(5, 6)
    expect(computeCounterRate(20, 20, 2)).toBe(0)
    // Counter reset (server restart): curr < prev -> treats as restarted from 0
    expect(computeCounterRate(100, 6, 2)).toBeCloseTo(3, 6)
    expect(computeCounterRate(10, 20, 0)).toBe(0)
  })

  it('interpolates p50, p95, and p99 from cumulative histogram buckets', () => {
    const buckets = [
      { le: 0.1, count: 50 },
      { le: 0.5, count: 95 },
      { le: 1.0, count: 99 },
      { le: Number.POSITIVE_INFINITY, count: 100 },
    ]

    expect(computeHistogramQuantile(buckets, 0.5)).toBeCloseTo(0.1, 6)
    expect(computeHistogramQuantile(buckets, 0.95)).toBeCloseTo(0.5, 6)
    expect(computeHistogramQuantile(buckets, 0.99)).toBeCloseTo(1.0, 6)

    // Mid-bucket linear interpolation: rank = 0.5 * 100 = 50 -> between [0.1, 0.5]
    const midBuckets = [
      { le: 0.1, count: 25 },
      { le: 0.5, count: 75 },
      { le: Number.POSITIVE_INFINITY, count: 100 },
    ]
    // rank 50 is halfway through [25..75], so halfway between 0.1 and 0.5 = 0.3
    expect(computeHistogramQuantile(midBuckets, 0.5)).toBeCloseTo(0.3, 6)
    // rank 95 falls in +Inf -> returns highest finite bound (0.5)
    expect(computeHistogramQuantile(midBuckets, 0.95)).toBeCloseTo(0.5, 6)
  })

  it('computes delta quantiles across scrapes and falls back to cumulative when idle', () => {
    const prev = {
      buckets: [
        { le: 0.1, count: 10 },
        { le: 1.0, count: 10 },
        { le: Number.POSITIVE_INFINITY, count: 10 },
      ],
      sum: 0.5,
      count: 10,
    }
    const currWithSlowBurst = {
      buckets: [
        { le: 0.1, count: 10 },
        { le: 1.0, count: 20 },
        { le: Number.POSITIVE_INFINITY, count: 20 },
      ],
      sum: 8.5,
      count: 20,
    }

    const q = computeHistogramQuantiles(prev, currWithSlowBurst)
    // Delta has 10 observations all in (0.1, 1.0] -> p50 = 0.1 + 0.9 * 0.5 = 0.55
    expect(q.p50).toBeCloseTo(0.55, 6)

    // No new observations -> falls back to cumulative
    const qIdle = computeHistogramQuantiles(currWithSlowBurst, currWithSlowBurst)
    expect(qIdle.p50).toBeCloseTo(0.1, 6)
  })

  it('treats idle zero-only server output as no dc activity', () => {
    const idleText = `
# HELP dc_parallel_entry Items whose steps started
# TYPE dc_parallel_entry counter
dc_parallel_entry_total 0.0
jvm_memory_used_bytes{area="heap"} 12345678
`
    expect(hasDcMetricsActivity(parsePrometheusText(idleText))).toBe(false)
  })

  it('caps rolling buffer to 10 minutes and 300 samples', () => {
    let buffer = createEmptyMetricsBuffer()
    const start = 1_700_000_000_000

    for (let i = 0; i < METRICS_MAX_SAMPLES + 25; i++) {
      const ts = start + i * 2_000
      const sample = `
dc_worker_started_total{specification="acme-orders"} 1
dc_client_request_started_total{location="https://acme.example"} ${i * 4}
`
      buffer = appendMetricsSample(buffer, sample, ts)
    }

    expect(buffer.hasActivity).toBe(true)
    expect(buffer.points.length).toBe(METRICS_MAX_SAMPLES)
    expect(buffer.points[buffer.points.length - 1]!.requestsStartedRate).toBeCloseTo(2, 6)

    // Jumping > 10 minutes prunes old points
    const laterTs = start + (METRICS_MAX_SAMPLES + 25) * 2_000 + METRICS_WINDOW_MS + 10_000
    buffer = appendMetricsSample(
      buffer,
      'dc_worker_started_total{specification="acme-orders"} 2\n',
      laterTs,
    )
    expect(buffer.points.length).toBe(1)
  })
})
