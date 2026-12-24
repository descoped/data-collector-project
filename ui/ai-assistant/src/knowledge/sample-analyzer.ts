/**
 * What a JSON response holds that a specification needs, found by reading it: its lists, the fields of their entries,
 * which of them can be a key or a time, and what can lead to the next page. It gives names, types and counts and no
 * value, so a specification can be written from it without the data of the source reaching a model vendor.
 */
export interface SampleAnalysis {
  /** `json`, or `ndjson`: one JSON document in each line. */
  readonly format: 'json' | 'ndjson'
  readonly lists: readonly SampleList[]
  /** Fields outside the lists that a `next` or a `stop when` could read. */
  readonly paging: readonly { readonly query: string; readonly type: string }[]
  /** What was left out, when the document has more than is shown. */
  readonly omitted?: string
}

export interface SampleList {
  /** The jq query of the entries, as an `items` line has it. */
  readonly items: string
  readonly entries: number
  readonly fields: readonly SampleField[]
  /** The fields that every entry has, with a value of its own each: a `key` reads one. */
  readonly keys: readonly string[]
  /** The fields that hold a time in every entry that has them. */
  readonly times: readonly string[]
}

export interface SampleField {
  /** The jq query of the field on an entry, as a `key` line has it. */
  readonly query: string
  readonly type: string
  /** In how many of the entries it is, when not in all. */
  readonly presentIn?: number
}

const MOST_LISTS = 12
const MOST_FIELDS = 40
const MOST_PAGING = 20
const MOST_DEPTH = 8
const FIELD_DEPTH = 3
/** A list is judged by at most this many of its entries. */
const MOST_ENTRIES = 2_000

const PAGING_NAME = /next|cursor|token|page|offset|limit|total|count|more|last|skip|link|continu/i
const TIME = /^\d{4}-\d{2}-\d{2}(?:[T ]\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?(?:Z|[+-]\d{2}:?\d{2})?)?$/

type JsonRecord = Record<string, unknown>

function isRecord(value: unknown): value is JsonRecord {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

/** The step of a jq path to a field: `.name`, or `["a name"]` for a name that is no identifier. */
function step(path: string, name: string): string {
  if (/^[A-Za-z_]\w*$/.test(name)) return `${path === '.' ? '' : path}.${name}`
  return `${path}[${JSON.stringify(name)}]`
}

function typeOf(value: unknown): string {
  if (value === null) return 'null'
  if (Array.isArray(value)) return 'array'
  if (typeof value === 'number') return Number.isInteger(value) ? 'integer' : 'number'
  if (typeof value !== 'string') return typeof value
  if (TIME.test(value)) return value.length === 10 ? 'string (date)' : 'string (date and time)'
  if (/^https?:\/\//.test(value)) return 'string (URL)'
  if (/^\d+$/.test(value)) return 'string (digits)'
  return 'string'
}

/** Reads the document: JSON, or one JSON document in each line. `null` when it is neither. */
function parse(text: string): { format: 'json' | 'ndjson'; value: unknown } | null {
  try {
    return { format: 'json', value: JSON.parse(text) }
  } catch {
    const lines = text.split('\n').filter((line) => line.trim().length > 0)
    if (lines.length < 2) return null
    try {
      return { format: 'ndjson', value: lines.map((line): unknown => JSON.parse(line)) }
    } catch {
      return null
    }
  }
}

function analyzeList(items: string, all: readonly unknown[]): SampleList {
  const entries = all.slice(0, MOST_ENTRIES)
  const seen = new Map<string, { types: Set<string>; count: number; distinct: Set<unknown>; scalar: boolean }>()
  const visit = (value: unknown, path: string, depth: number): void => {
    if (isRecord(value) && depth < FIELD_DEPTH) {
      for (const [name, inner] of Object.entries(value)) visit(inner, step(path, name), depth + 1)
      if (depth > 0) return
    }
    if (depth === 0 && isRecord(value)) return
    const field = seen.get(path) ?? { types: new Set<string>(), count: 0, distinct: new Set<unknown>(), scalar: true }
    field.types.add(typeOf(value))
    field.count += 1
    field.distinct.add(value)
    field.scalar &&= typeof value === 'string' || typeof value === 'number'
    seen.set(path, field)
  }
  for (const entry of entries) visit(entry, '.', 0)

  const fields = [...seen]
  const nested = (query: string): number => query.split('.').length
  return {
    items,
    entries: all.length,
    fields: fields.slice(0, MOST_FIELDS).map(([query, field]) => ({
      query,
      type: [...field.types].sort().join(' or '),
      ...(field.count < entries.length ? { presentIn: field.count } : {}),
    })),
    keys: fields
      .filter(([, field]) => field.scalar && field.count === entries.length && field.distinct.size === entries.length)
      .filter(([, field]) => ![...field.types].some((type) => type === 'number'))
      .map(([query]) => query)
      .sort((a, b) => Number(/id\W*$/i.test(b)) - Number(/id\W*$/i.test(a)) || nested(a) - nested(b))
      .slice(0, 8),
    times: fields
      .filter(([, field]) => [...field.types].every((type) => type.startsWith('string (date') || type === 'null'))
      .filter(([, field]) => [...field.types].some((type) => type !== 'null'))
      .map(([query]) => query)
      .slice(0, 8),
  }
}

/** Analyzes a response. `null` when it is not JSON, for example since it was cut off. */
export function analyzeSample(text: string): SampleAnalysis | null {
  const parsed = parse(text)
  if (parsed === null) return null

  const lists: SampleList[] = []
  const paging: { query: string; type: string }[] = []
  let more = false

  const walk = (value: unknown, path: string, depth: number): void => {
    if (depth > MOST_DEPTH) {
      more = true
      return
    }
    if (Array.isArray(value)) {
      if (lists.length === MOST_LISTS) {
        more = true
        return
      }
      const items = `${path}[]`
      lists.push(analyzeList(items, value))
      // The lists within the entries are read from the first entry, where a `for each` of its own would start.
      if (isRecord(value[0])) walkFields(value[0], items, depth + 1, false)
      return
    }
    if (isRecord(value)) walkFields(value, path, depth, true)
  }
  const walkFields = (record: JsonRecord, path: string, depth: number, outside: boolean): void => {
    for (const [name, inner] of Object.entries(record)) {
      const query = step(path, name)
      if (Array.isArray(inner) || isRecord(inner)) {
        if (outside || Array.isArray(inner)) walk(inner, query, depth + 1)
      } else if (outside && (PAGING_NAME.test(query) || typeOf(inner) === 'string (URL)')) {
        if (paging.length < MOST_PAGING) paging.push({ query, type: typeOf(inner) })
        else more = true
      }
    }
  }
  walk(parsed.value, '.', 0)

  lists.sort((a, b) => b.entries - a.entries)
  return {
    format: parsed.format,
    lists,
    paging,
    ...(more || lists.some((list) => list.fields.length === MOST_FIELDS)
      ? { omitted: 'The document has more lists, fields or levels than are shown.' }
      : {}),
  }
}
