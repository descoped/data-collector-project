/**
 * Pure Prometheus text-exposition format parser, counter-rate calculator,
 * and cumulative histogram quantile interpolator (FR-30).
 */

export type MetricType = 'counter' | 'gauge' | 'histogram' | 'summary' | 'untyped'

export interface MetricSample {
  name: string
  labels: Record<string, string>
  value: number
  timestamp?: number
}

export interface MetricFamily {
  name: string
  help: string
  type: MetricType
  samples: MetricSample[]
}

export interface ParsedPrometheusMetrics {
  families: Map<string, MetricFamily>
  samplesByName: Map<string, MetricSample[]>
}

export interface HistogramBucket {
  le: number
  count: number
}

export interface HistogramData {
  buckets: HistogramBucket[]
  sum: number
  count: number
}

export interface QuantileSummary {
  p50: number | null
  p95: number | null
  p99: number | null
}

function unescapePrometheusString(raw: string): string {
  let out = ''
  for (let i = 0; i < raw.length; i++) {
    const ch = raw[i]
    if (ch === '\\' && i + 1 < raw.length) {
      const next = raw[i + 1]
      if (next === 'n') {
        out += '\n'
        i++
        continue
      }
      if (next === '"' || next === '\\') {
        out += next
        i++
        continue
      }
    }
    out += ch
  }
  return out
}

function parseNumberToken(token: string): number {
  if (token === '+Inf' || token === 'Inf') return Number.POSITIVE_INFINITY
  if (token === '-Inf') return Number.NEGATIVE_INFINITY
  if (token === 'NaN') return Number.NaN
  return Number(token)
}

function parseLabels(labelBody: string): Record<string, string> {
  const labels: Record<string, string> = {}
  let i = 0
  const len = labelBody.length

  while (i < len) {
    while (i < len && (labelBody[i] === ' ' || labelBody[i] === '\t' || labelBody[i] === ',')) {
      i++
    }
    if (i >= len) break

    const keyStart = i
    while (i < len && labelBody[i] !== '=' && labelBody[i] !== ',' && labelBody[i] !== ' ') {
      i++
    }
    const key = labelBody.slice(keyStart, i).trim()
    while (i < len && (labelBody[i] === ' ' || labelBody[i] === '\t')) i++
    if (i >= len || labelBody[i] !== '=') break
    i++ // skip '='
    while (i < len && (labelBody[i] === ' ' || labelBody[i] === '\t')) i++
    if (i >= len || labelBody[i] !== '"') break
    i++ // skip opening '"'

    let rawVal = ''
    while (i < len) {
      const ch = labelBody[i]
      if (ch === '\\' && i + 1 < len) {
        rawVal += ch + labelBody[i + 1]
        i += 2
        continue
      }
      if (ch === '"') {
        i++
        break
      }
      rawVal += ch
      i++
    }

    if (key) {
      labels[key] = unescapePrometheusString(rawVal)
    }
  }

  return labels
}

function parseSampleLine(line: string): MetricSample | null {
  let i = 0
  const len = line.length
  while (i < len && (line[i] === ' ' || line[i] === '\t')) i++
  if (i >= len) return null

  const nameStart = i
  while (i < len && line[i] !== '{' && line[i] !== ' ' && line[i] !== '\t') {
    i++
  }
  const name = line.slice(nameStart, i)
  if (!name) return null

  let labels: Record<string, string> = {}
  if (i < len && line[i] === '{') {
    i++ // skip '{'
    const labelStart = i
    let inQuotes = false
    while (i < len) {
      const ch = line[i]
      if (ch === '\\' && inQuotes && i + 1 < len) {
        i += 2
        continue
      }
      if (ch === '"') {
        inQuotes = !inQuotes
      } else if (ch === '}' && !inQuotes) {
        break
      }
      i++
    }
    if (i >= len || line[i] !== '}') return null
    labels = parseLabels(line.slice(labelStart, i))
    i++ // skip '}'
  }

  const rest = line.slice(i).trim()
  if (!rest) return null
  const parts = rest.split(/\s+/)
  const value = parseNumberToken(parts[0] ?? '')
  if (Number.isNaN(value) && parts[0] !== 'NaN') return null

  let timestamp: number | undefined
  if (parts.length > 1) {
    const parsedTs = Number(parts[1])
    if (Number.isFinite(parsedTs)) {
      timestamp = parsedTs
    }
  }

  return { name, labels, value, timestamp }
}

function resolveFamilyName(sampleName: string, families: Map<string, MetricFamily>): string {
  if (families.has(sampleName)) return sampleName
  for (const suffix of ['_bucket', '_sum', '_count', '_total', '_created']) {
    if (sampleName.endsWith(suffix)) {
      const base = sampleName.slice(0, -suffix.length)
      if (families.has(base)) return base
    }
  }
  return sampleName
}

function getOrCreateFamily(families: Map<string, MetricFamily>, name: string): MetricFamily {
  let family = families.get(name)
  if (!family) {
    family = { name, help: '', type: 'untyped', samples: [] }
    families.set(name, family)
  }
  return family
}

export function parsePrometheusText(text: string): ParsedPrometheusMetrics {
  const families = new Map<string, MetricFamily>()
  const samplesByName = new Map<string, MetricSample[]>()
  const lines = text.split(/\r?\n/)

  for (const rawLine of lines) {
    const line = rawLine.trim()
    if (!line) continue

    if (line.startsWith('#')) {
      const helpMatch = /^#\s+HELP\s+([^\s]+)\s*(.*)$/.exec(line)
      if (helpMatch) {
        const family = getOrCreateFamily(families, helpMatch[1]!)
        family.help = unescapePrometheusString(helpMatch[2] ?? '')
        continue
      }
      const typeMatch = /^#\s+TYPE\s+([^\s]+)\s+([^\s]+)$/.exec(line)
      if (typeMatch) {
        const family = getOrCreateFamily(families, typeMatch[1]!)
        const rawType = (typeMatch[2] ?? 'untyped').toLowerCase()
        if (
          rawType === 'counter' ||
          rawType === 'gauge' ||
          rawType === 'histogram' ||
          rawType === 'summary' ||
          rawType === 'untyped'
        ) {
          family.type = rawType
        }
        continue
      }
      continue
    }

    const sample = parseSampleLine(line)
    if (!sample) continue

    const familyName = resolveFamilyName(sample.name, families)
    const family = getOrCreateFamily(families, familyName)
    family.samples.push(sample)

    let list = samplesByName.get(sample.name)
    if (!list) {
      list = []
      samplesByName.set(sample.name, list)
    }
    list.push(sample)
  }

  return { families, samplesByName }
}

function matchesLabels(sample: MetricSample, filter?: Record<string, string>): boolean {
  if (!filter) return true
  for (const [key, expected] of Object.entries(filter)) {
    if (sample.labels[key] !== expected) return false
  }
  return true
}

export function getSamples(
  parsed: ParsedPrometheusMetrics,
  nameOrNames: string | readonly string[],
  filter?: Record<string, string>,
): MetricSample[] {
  const names = Array.isArray(nameOrNames) ? nameOrNames : [nameOrNames]
  for (const name of names) {
    const samples = parsed.samplesByName.get(name)
    if (samples && samples.length > 0) {
      return filter ? samples.filter((s) => matchesLabels(s, filter)) : samples
    }
  }
  return []
}

export function sumMetric(
  parsed: ParsedPrometheusMetrics,
  nameOrNames: string | readonly string[],
  filter?: Record<string, string>,
): number {
  const samples = getSamples(parsed, nameOrNames, filter)
  let total = 0
  for (const sample of samples) {
    if (Number.isFinite(sample.value)) {
      total += sample.value
    }
  }
  return total
}

export function groupMetricByLabel(
  parsed: ParsedPrometheusMetrics,
  nameOrNames: string | readonly string[],
  labelKey: string,
): Record<string, number> {
  const samples = getSamples(parsed, nameOrNames)
  const grouped: Record<string, number> = {}
  for (const sample of samples) {
    if (!Number.isFinite(sample.value)) continue
    const key = sample.labels[labelKey] ?? ''
    grouped[key] = (grouped[key] ?? 0) + sample.value
  }
  return grouped
}

export function getHistogram(
  parsed: ParsedPrometheusMetrics,
  baseNameOrNames: string | readonly string[],
  filter?: Record<string, string>,
): HistogramData {
  const bases = Array.isArray(baseNameOrNames) ? baseNameOrNames : [baseNameOrNames]
  let chosenBase = bases[0] ?? ''
  for (const base of bases) {
    if (
      (parsed.samplesByName.get(`${base}_bucket`)?.length ?? 0) > 0 ||
      (parsed.samplesByName.get(`${base}_count`)?.length ?? 0) > 0
    ) {
      chosenBase = base
      break
    }
  }

  const bucketSamples = getSamples(parsed, `${chosenBase}_bucket`, filter)
  const bucketTotals = new Map<number, number>()
  for (const sample of bucketSamples) {
    const leRaw = sample.labels.le
    if (leRaw === undefined) continue
    const le = parseNumberToken(leRaw)
    if (Number.isNaN(le) || !Number.isFinite(sample.value)) continue
    bucketTotals.set(le, (bucketTotals.get(le) ?? 0) + sample.value)
  }

  const buckets: HistogramBucket[] = Array.from(bucketTotals.entries())
    .map(([le, count]) => ({ le, count }))
    .sort((a, b) => a.le - b.le)

  const sum = sumMetric(parsed, `${chosenBase}_sum`, filter)
  const count = sumMetric(parsed, `${chosenBase}_count`, filter)

  return { buckets, sum, count }
}

/**
 * Computes per-second rate from two consecutive counter readings.
 * Handles counter resets (curr < prev) by treating the counter as restarted at 0.
 */
export function computeCounterRate(prevValue: number, currValue: number, dtSeconds: number): number {
  if (!Number.isFinite(dtSeconds) || dtSeconds <= 0) return 0
  if (!Number.isFinite(currValue)) return 0
  if (!Number.isFinite(prevValue) || currValue < prevValue) {
    return Math.max(0, currValue) / dtSeconds
  }
  return (currValue - prevValue) / dtSeconds
}

/**
 * Computes delta histogram buckets between two consecutive scrapes, handling counter resets.
 */
export function computeDeltaHistogram(prev: HistogramData | null, curr: HistogramData): HistogramData {
  if (!prev || prev.buckets.length === 0) {
    return curr
  }
  const prevMap = new Map<number, number>()
  for (const b of prev.buckets) {
    prevMap.set(b.le, b.count)
  }

  const resetDetected = curr.count < prev.count
  const buckets = curr.buckets.map((b) => {
    const prevCount = prevMap.get(b.le) ?? 0
    const delta = resetDetected || b.count < prevCount ? b.count : b.count - prevCount
    return { le: b.le, count: Math.max(0, delta) }
  })
  const count = resetDetected ? curr.count : Math.max(0, curr.count - prev.count)
  const sum = resetDetected || curr.sum < prev.sum ? curr.sum : Math.max(0, curr.sum - prev.sum)
  return { buckets, sum, count }
}

/**
 * Standard Prometheus histogram_quantile linear interpolation across cumulative buckets.
 */
export function computeHistogramQuantile(buckets: HistogramBucket[], quantile: number): number | null {
  if (buckets.length === 0) return null
  const sorted = [...buckets].sort((a, b) => a.le - b.le)
  const total = sorted[sorted.length - 1]?.count ?? 0
  if (!Number.isFinite(total) || total <= 0) return null

  const q = Math.min(1, Math.max(0, quantile))
  const rank = q * total

  for (let i = 0; i < sorted.length; i++) {
    const bucket = sorted[i]!
    if (bucket.count >= rank) {
      if (!Number.isFinite(bucket.le)) {
        // Rank falls in +Inf bucket: return highest finite upper bound (Prometheus convention)
        for (let j = i - 1; j >= 0; j--) {
          if (Number.isFinite(sorted[j]!.le)) {
            return sorted[j]!.le
          }
        }
        return 0
      }

      const lowerBound = i === 0 ? 0 : sorted[i - 1]!.le
      const lowerCount = i === 0 ? 0 : sorted[i - 1]!.count
      const bucketCount = bucket.count - lowerCount
      if (bucketCount <= 0) {
        return bucket.le
      }
      const fraction = (rank - lowerCount) / bucketCount
      return lowerBound + (bucket.le - lowerBound) * Math.min(1, Math.max(0, fraction))
    }
  }

  return null
}

/**
 * Computes p50 / p95 / p99 from recent delta observations when present,
 * falling back to cumulative histogram counts when no new observations occurred in the interval.
 */
export function computeHistogramQuantiles(prev: HistogramData | null, curr: HistogramData): QuantileSummary {
  const delta = computeDeltaHistogram(prev, curr)
  const source = delta.count > 0 ? delta : curr
  if (source.count <= 0 || source.buckets.length === 0) {
    return { p50: null, p95: null, p99: null }
  }
  return {
    p50: computeHistogramQuantile(source.buckets, 0.5),
    p95: computeHistogramQuantile(source.buckets, 0.95),
    p99: computeHistogramQuantile(source.buckets, 0.99),
  }
}

/**
 * Returns true if any dc_* metric indicates task, request, content-stream, or host-limiter activity.
 * Ignores unlabelled zero-valued counters (such as dc_parallel_entry_total 0.0 on a fresh idle server).
 */
export function hasDcMetricsActivity(parsed: ParsedPrometheusMetrics): boolean {
  for (const [sampleName, samples] of parsed.samplesByName.entries()) {
    if (!sampleName.startsWith('dc_')) continue
    for (const sample of samples) {
      if (
        sampleName === 'dc_host_limit' ||
        sampleName === 'dc_host_in_flight' ||
        sampleName === 'dc_host_budget_units'
      ) {
        return true
      }
      if (Number.isFinite(sample.value) && sample.value > 0) {
        return true
      }
    }
  }
  return false
}
