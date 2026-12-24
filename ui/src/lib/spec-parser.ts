/**
 * Pure client-side parser for dc specification texts (FR-08, FR-12, FR-26).
 *
 * Extracts header metadata, `uses`, `parameter` declarations, functions
 * (request functions, feeds, crawls, journeys, connectors), and dry-run
 * refusal hints without calling the server.
 */

export type ParameterKind = 'string' | 'number' | 'boolean'

export interface ParsedParameter {
  name: string
  defaultValue: string
  kind: ParameterKind
  line: number
}

export type FunctionKind =
  | 'get'
  | 'post'
  | 'put'
  | 'delete'
  | 'feed'
  | 'crawl'
  | 'journey'
  | 'connector'

export interface ParsedFunction {
  id: string
  kind: FunctionKind
  params: string[]
  line: number
  hasProcessStep: boolean
  /** True when a feed uses `start <var> = request ...` or `start <var> = call ...` without a static default. */
  hasRequestStart: boolean
  startPagingVar: string | null
  startPagingDefault: string | null
}

export interface ParsedSpecification {
  specificationId: string | null
  title: string | null
  topic: string | null
  uses: Array<{ feature: string; version: string }>
  parameters: ParsedParameter[]
  functions: ParsedFunction[]
  hasFeed: boolean
  hasCarry: boolean
  hasBulk: boolean
  hasCrawl: boolean
  hasJourney: boolean
  hasConnector: boolean
  hasProcessStep: boolean
}

function stripCommentsAndStringsForBraces(line: string): string {
  let out = ''
  let inDouble = false
  let inSingle = false
  let escaped = false

  for (let i = 0; i < line.length; i++) {
    const ch = line[i]!
    const next = line[i + 1]

    if (!inDouble && !inSingle && ((ch === '/' && next === '/') || ch === '#')) {
      break
    }

    if (escaped) {
      escaped = false
      out += ' '
      continue
    }

    if ((inDouble || inSingle) && ch === '\\') {
      escaped = true
      out += ' '
      continue
    }

    if (ch === '"' && !inSingle) {
      inDouble = !inDouble
      out += ' '
      continue
    }

    if (ch === "'" && !inDouble) {
      inSingle = !inSingle
      out += ' '
      continue
    }

    out += inDouble || inSingle ? ' ' : ch
  }

  return out
}

function stripLineComment(line: string): string {
  let inDouble = false
  let inSingle = false
  let escaped = false
  for (let i = 0; i < line.length; i++) {
    const ch = line[i]!
    const next = line[i + 1]
    if (!inDouble && !inSingle && ((ch === '/' && next === '/') || ch === '#')) {
      return line.slice(0, i)
    }
    if (escaped) {
      escaped = false
      continue
    }
    if ((inDouble || inSingle) && ch === '\\') {
      escaped = true
      continue
    }
    if (ch === '"' && !inSingle) inDouble = !inDouble
    if (ch === "'" && !inDouble) inSingle = !inSingle
  }
  return line
}

function parseParameterValue(raw: string): { defaultValue: string; kind: ParameterKind } {
  const trimmed = raw.trim()
  if (trimmed.startsWith('"') && trimmed.endsWith('"') && trimmed.length >= 2) {
    return { defaultValue: trimmed.slice(1, -1), kind: 'string' }
  }
  if (trimmed === 'true' || trimmed === 'false') {
    return { defaultValue: trimmed, kind: 'boolean' }
  }
  if (/^-?\d+(?:\.\d+)?$/.test(trimmed)) {
    return { defaultValue: trimmed, kind: 'number' }
  }
  return { defaultValue: trimmed, kind: 'string' }
}

const KNOWN_CONNECTOR_WORDS = new Set(['sharepoint'])

export function parseSpecification(text: string): ParsedSpecification {
  const lines = text.split(/\r?\n/)
  let specificationId: string | null = null
  let title: string | null = null
  let topic: string | null = null
  const uses: Array<{ feature: string; version: string }> = []
  const parameters: ParsedParameter[] = []
  const functions: ParsedFunction[] = []

  let depth = 0
  let currentFn: ParsedFunction | null = null
  let currentFnBodyDepth = 0
  let hasCarry = false
  let hasBulk = false

  for (let idx = 0; idx < lines.length; idx++) {
    const lineNo = idx + 1
    const clean = stripLineComment(lines[idx]!).trim()
    const braceLine = stripCommentsAndStringsForBraces(lines[idx]!)

    if (clean) {
      // Specification header (top level, depth 0)
      if (depth === 0 && specificationId === null) {
        const specMatch = clean.match(/^specification\s+([A-Za-z_][A-Za-z0-9_-]*)\s+"([^"]*)"/)
        if (specMatch) {
          specificationId = specMatch[1] ?? null
          title = specMatch[2] ?? null
        }
      }

      // Inside specification body (depth 1)
      if (depth === 1) {
        const usesMatch = clean.match(/^uses\s+(.+)$/)
        if (usesMatch) {
          const items = usesMatch[1]!.split(',')
          for (const item of items) {
            const m = item.trim().match(/^([A-Za-z_][A-Za-z0-9_-]*)\s+([0-9]+(?:\.[0-9]+)?)$/)
            if (m) {
              uses.push({ feature: m[1]!, version: m[2]! })
            }
          }
        }

        const topicMatch = clean.match(/^topic\s+"([^"]*)"/)
        if (topicMatch) {
          topic = topicMatch[1] ?? null
        }

        const paramMatch = clean.match(/^parameter\s+([A-Za-z_][A-Za-z0-9_-]*)\s*=\s*(.+)$/)
        if (paramMatch) {
          const { defaultValue, kind } = parseParameterValue(paramMatch[2]!)
          parameters.push({
            name: paramMatch[1]!,
            defaultValue,
            kind,
            line: lineNo,
          })
        }

        // Function declarations at depth 1
        const fnMatch = clean.match(
          /^(get|post|put|delete|feed|crawl|journey|sharepoint)\s+([A-Za-z_][A-Za-z0-9_-]*)(?:\(([^)]*)\))?\b/,
        )
        if (fnMatch) {
          const rawKind = fnMatch[1]!
          const kind: FunctionKind = KNOWN_CONNECTOR_WORDS.has(rawKind)
            ? 'connector'
            : (rawKind as FunctionKind)
          const id = fnMatch[2]!
          const rawParams = fnMatch[3]
            ? fnMatch[3]
                .split(',')
                .map((p) => p.trim())
                .filter(Boolean)
            : []

          const fn: ParsedFunction = {
            id,
            kind,
            params: rawParams,
            line: lineNo,
            hasProcessStep: false,
            hasRequestStart: false,
            startPagingVar: null,
            startPagingDefault: null,
          }
          functions.push(fn)
          currentFn = fn
          currentFnBodyDepth = depth + 1
        }
      } else if (currentFn && depth >= currentFnBodyDepth) {
        // Inspect function body for `process`, `carry`, bulk `items`, and feed `start`
        if (/^process\b/.test(clean)) {
          currentFn.hasProcessStep = true
        }
        if (/^carry\b/.test(clean)) {
          hasCarry = true
        }
        if (/^items\s+(?:json-items|xml-items)\b/.test(clean)) {
          hasBulk = true
        }
        if (currentFn.kind === 'feed') {
          const startMatch = clean.match(/^start\s+([A-Za-z_][A-Za-z0-9_-]*)\s*=\s*(.+)$/)
          if (startMatch) {
            currentFn.startPagingVar = startMatch[1]!
            const rhs = startMatch[2]!.trim()
            if (/^(request|get|post|put|delete|call)\b/.test(rhs)) {
              currentFn.hasRequestStart = true
              currentFn.startPagingDefault = null
            } else {
              const parsed = parseParameterValue(rhs)
              currentFn.startPagingDefault = parsed.defaultValue
            }
          } else {
            const startBlockMatch = clean.match(/^start\s+([A-Za-z_][A-Za-z0-9_-]*)\s+(?:from|by)\b/)
            if (startBlockMatch) {
              currentFn.startPagingVar = startBlockMatch[1]!
              currentFn.hasRequestStart = true
            }
          }
        }
      }
    }

    for (const ch of braceLine) {
      if (ch === '{') depth++
      else if (ch === '}') depth = Math.max(0, depth - 1)
    }

    if (currentFn && depth < currentFnBodyDepth) {
      currentFn = null
    }
  }

  const hasFeed = functions.some((f) => f.kind === 'feed')
  const hasCrawl =
    functions.some((f) => f.kind === 'crawl') || uses.some((u) => u.feature === 'crawl')
  const hasJourney = functions.some((f) => f.kind === 'journey')
  const hasConnector = functions.some((f) => f.kind === 'connector')
  const hasProcessStep = functions.some((f) => f.hasProcessStep)

  return {
    specificationId,
    title,
    topic,
    uses,
    parameters,
    functions,
    hasFeed,
    hasCarry,
    hasBulk,
    hasCrawl,
    hasJourney,
    hasConnector,
    hasProcessStep,
  }
}

/**
 * Computes client-side dry-run refusal reasons (FR-12) so the Run button can
 * explain why a function cannot be dry-run before calling the server.
 */
export function getDryRunRefusalReason(
  parsed: ParsedSpecification,
  functionId: string | null,
  providedArguments: Record<string, string | number | boolean | null | undefined> = {},
): string | null {
  if (!functionId) {
    if (parsed.functions.length === 0) {
      return 'Add a request function, feed or crawl to run a dry run.'
    }
    return 'Choose a function for the dry run.'
  }

  const fn = parsed.functions.find((f) => f.id === functionId)
  if (!fn) {
    return null
  }

  if (fn.kind === 'journey') {
    return 'A dry run does not support a journey'
  }
  if (fn.kind === 'connector') {
    return 'A dry run does not support a connector'
  }
  if (fn.hasProcessStep) {
    return 'A dry run does not support a function with a process step'
  }
  if (fn.kind === 'feed' && fn.hasRequestStart && fn.startPagingVar) {
    const val = providedArguments[fn.startPagingVar]
    if (val === undefined || val === null || String(val).trim() === '') {
      return 'Enter the paging value'
    }
  }

  return null
}
