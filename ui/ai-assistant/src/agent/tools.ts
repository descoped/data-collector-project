import { isStrictConformant, type JsonObject, type ToolDefinition } from '@descoped/llm-client'
import type { DcCapabilities, DcClient } from '../dc/client.js'
import {
  analyzeOperatorRequirements,
  extractConfigKeyNames,
  type OperatorRequirement,
} from '../dc/spec-analyzer.js'
import type { EphemeralDocStore } from '../knowledge/doc-inspector.js'
import type { KnowledgeBase } from '../knowledge/index.js'
import type { LiveLanguageCache } from '../knowledge/language-cache.js'

export interface SpecEditProposal {
  readonly kind: 'spec_edit'
  readonly payload: {
    readonly specification: string
    readonly title: string
    readonly summary: string
    readonly valid: boolean
    readonly errorCount: number
    readonly warningCount: number
    readonly diagnostics: readonly {
      readonly severity: string
      readonly code: string
      readonly line: number | null
      readonly column: number | null
      readonly message: string
    }[]
    readonly operatorRequirements: readonly OperatorRequirement[]
    readonly notes: readonly string[]
  }
}

export interface DryRunFixtureProposal {
  readonly kind: 'dry_run_fixture'
  readonly payload: {
    readonly functionName: string
    readonly status: number
    readonly headers: Record<string, string>
    readonly body: string
    readonly arguments: Record<string, string>
    readonly parameters: Record<string, string>
    readonly summary: string
  }
}

export interface UiActionProposal {
  readonly kind: 'action'
  readonly payload: {
    readonly action: 'start_test_run' | 'open_limits' | 'open_language' | 'open_draft'
    readonly label: string
    readonly reason: string
    readonly target: string
    readonly limit?: number
  }
}

export type AssistantProposal = SpecEditProposal | DryRunFixtureProposal | UiActionProposal

export interface ToolRunContext {
  readonly bearerToken: string | null
  readonly dc: DcClient
  readonly kb: KnowledgeBase
  readonly languageCache: LiveLanguageCache
  readonly docStore: EphemeralDocStore
  readonly capabilities: DcCapabilities
  readonly onProposal: (proposal: AssistantProposal) => void
  readonly signal?: AbortSignal
}

export interface ToolDispatchResult {
  readonly ok: boolean
  readonly summary: string
  readonly output: string
}

/** Wrap untrusted external content in explicit XML data delimiters to mitigate prompt injection. */
export function fenceUntrusted(kind: string, content: string): string {
  return `<untrusted_source_data kind="${kind}">\n${content}\n</untrusted_source_data>`
}

function strictSchema(properties: Record<string, unknown>): JsonObject {
  const schema: JsonObject = {
    type: 'object',
    properties: properties as JsonObject,
    required: Object.keys(properties),
    additionalProperties: false,
  }
  if (!isStrictConformant(schema)) {
    throw new Error(`Tool schema failed isStrictConformant check: ${JSON.stringify(schema)}`)
  }
  return schema
}

const NULLABLE_STR = { anyOf: [{ type: 'string' }, { type: 'null' }] }
const NULLABLE_INT = { anyOf: [{ type: 'integer' }, { type: 'null' }] }
const NULLABLE_BOOL = { anyOf: [{ type: 'boolean' }, { type: 'null' }] }

export function buildToolDefinitions(capabilities: DcCapabilities): readonly ToolDefinition[] {
  const tools: ToolDefinition[] = [
    {
      name: 'get_language_feature',
      description:
        'Read live dc language grammar, blocks, words, functions, signers, options, and diagnostic codes from the connected dc server (/language/<feature>/<version>). Pass block, word, or code to filter to exact entries.',
      input_schema: strictSchema({
        feature: { type: 'string', description: 'Feature name, e.g. api, auth, crawl, journey, jq, xpath, regex, css, browser, sharepoint, core' },
        version: { ...NULLABLE_STR, description: 'Optional major version (null for latest installed)' },
        block: { ...NULLABLE_STR, description: 'Optional block name filter, e.g. feed, crawl, oauth' },
        word: { ...NULLABLE_STR, description: 'Optional word name filter, e.g. carry, retry, limits' },
        code: { ...NULLABLE_STR, description: 'Optional diagnostic code substring filter' },
      }),
    },
    {
      name: 'lookup_diagnostic',
      description: 'Look up the exact meaning and owning feature of a dc diagnostic code (e.g. spec.not-in-uses, api.feed.next-missing).',
      input_schema: strictSchema({
        code: { type: 'string', description: 'Exact diagnostic code from dc validation or dry run' },
      }),
    },
    {
      name: 'read_dc_doc',
      description:
        'Read dc documentation sections (language/*.md, extensions/*.md, user/*.md). Omit heading (null) to get the document table of contents and section sizes; pass heading to read one section.',
      input_schema: strictSchema({
        doc: { type: 'string', description: 'Document id, e.g. language/auth.md, language/crawl.md, user/limits.md, user/security.md, extensions/sharepoint.md' },
        heading: { ...NULLABLE_STR, description: 'Section heading or slug to read, or null for table of contents' },
      }),
    },
    {
      name: 'get_example_spec',
      description:
        'Fetch one of dc\'s validated worked .dc example specifications (pass "list" to list all 13 examples, or a name such as acme-orders, acme-order-changes, acme-orders-oauth, acme-orders-limits, acme-export-journey, acme-site-crawl, browser-crawl, browser-journey).',
      input_schema: strictSchema({
        name: { type: 'string', description: 'Example name or "list"' },
      }),
    },
    {
      name: 'inspect_uploaded_doc',
      description:
        'Inspect an uploaded API document (OpenAPI, OData $metadata, AsciiDoc, Markdown) or sample JSON/XML response attached to this session. Supports targeted keyword search or section slicing.',
      input_schema: strictSchema({
        doc_id: { type: 'string', description: 'Uploaded document ID provided in the session context' },
        query: { ...NULLABLE_STR, description: 'Optional search term (path, schema name, header, endpoint) to extract matching lines' },
        section: { ...NULLABLE_STR, description: 'Optional heading/section substring to start reading from' },
        max_chars: { ...NULLABLE_INT, description: 'Max characters to return (500..24000, null for default 12000)' },
      }),
    },
    {
      name: 'validate_spec',
      description:
        'Validate a .dc specification against the running dc server (POST /specifications/validate). Returns valid flag and enriched diagnostics with line, column, code, and meaning.',
      input_schema: strictSchema({
        specification: { type: 'string', description: 'Full .dc specification text' },
        parameters_json: {
          ...NULLABLE_STR,
          description: 'Optional JSON object string of specification parameters / task settings, or null',
        },
      }),
    },
    {
      name: 'dry_run_spec',
      description:
        'Run one page of a .dc specification against a saved sample response with zero external network calls (POST /specifications/dry-run). Works on get, post, feed, crawl (not journey/connector/process).',
      input_schema: strictSchema({
        specification: { type: 'string', description: 'Full .dc specification text' },
        function_name: { type: 'string', description: 'Target function name inside the specification' },
        status: { type: 'integer', description: 'HTTP status code of the saved response, e.g. 200' },
        headers_json: {
          ...NULLABLE_STR,
          description: 'Optional JSON object string of response headers, e.g. {"content-type":"application/json"}, or null',
        },
        body: { type: 'string', description: 'Decoded UTF-8 response body text (JSON, XML, HTML, or plain text)' },
        arguments_json: {
          ...NULLABLE_STR,
          description: 'Optional JSON object string of function arguments or feed paging variable, or null',
        },
        parameters_json: {
          ...NULLABLE_STR,
          description: 'Optional JSON object string of specification parameters, or null',
        },
      }),
    },
    {
      name: 'get_server_health',
      description:
        'Read live dc server health: running workers, worker-history (last 25 completed/failed runs with failure-cause), host-state-store, and optionally configured property KEY NAMES only (never values).',
      input_schema: strictSchema({
        include_config_keys: { ...NULLABLE_BOOL, description: 'True to include configured data.collector.* key names (all values masked)' },
        include_history: { ...NULLABLE_BOOL, description: 'True to include worker-history entries and truncated failure causes' },
      }),
    },
    {
      name: 'list_running_tasks',
      description: 'List currently running tasks on dc (GET /tasks).',
      input_schema: strictSchema({}),
    },
    {
      name: 'get_host_limits',
      description: 'Inspect dc host limiter state (caps, spacing, active blocks, cooldowns, budgets) for all hosts or one specific host (GET /limits).',
      input_schema: strictSchema({
        host: { ...NULLABLE_STR, description: 'Specific hostname (e.g. api.example.com) or null for all hosts' },
      }),
    },
    {
      name: 'propose_spec_edit',
      description:
        'Present a verified .dc specification to the operator as a diff preview card with one-click undo-safe Apply to Editor. Automatically validates via dc and computes the operator config/secret binding checklist.',
      input_schema: strictSchema({
        specification: { type: 'string', description: 'Complete validated .dc specification text' },
        title: { type: 'string', description: 'Short card title, e.g. "Collect Acme orders with pagination"' },
        summary: { type: 'string', description: '1-2 sentence summary of what changed or what the spec collects' },
        notes: {
          type: 'array',
          items: { type: 'string' },
          description: 'Short operator notes (e.g. recommended test limit, dry-run caveats); empty array if none',
        },
      }),
    },
    {
      name: 'propose_dry_run_fixture',
      description: 'Offer a sample response fixture that the operator can load into the Dry Run panel with one click.',
      input_schema: strictSchema({
        function_name: { type: 'string', description: 'Function name to target in Dry Run' },
        status: { type: 'integer', description: 'HTTP status code' },
        headers_json: { type: 'string', description: 'JSON object string of response headers' },
        body: { type: 'string', description: 'Sample response body text' },
        arguments_json: { ...NULLABLE_STR, description: 'Optional JSON object string of arguments, or null' },
        parameters_json: { ...NULLABLE_STR, description: 'Optional JSON object string of parameters, or null' },
        summary: { type: 'string', description: 'Short description of the fixture' },
      }),
    },
    {
      name: 'propose_action',
      description:
        'Propose a human-confirmed UI navigation or launch action (never executes automatically). Use for suggesting a small-limit test run, opening host limits, or opening a language reference page.',
      input_schema: strictSchema({
        action: {
          type: 'string',
          enum: ['start_test_run', 'open_limits', 'open_language', 'open_draft'],
          description: 'UI action kind',
        },
        label: { type: 'string', description: 'Short button label, e.g. "Open Start Task (limit=10)"' },
        reason: { type: 'string', description: 'Plain-English explanation of why the operator should take this step' },
        target: { type: 'string', description: 'Host name, feature name, or spec name' },
        limit: { ...NULLABLE_INT, description: 'Suggested small test limit for start_test_run, or null' },
      }),
    },
  ]

  if (capabilities.format) {
    tools.push({
      name: 'format_spec',
      description: 'Format a syntactically valid .dc specification using dc\'s canonical formatter (POST /specifications/format).',
      input_schema: strictSchema({
        specification: { type: 'string', description: 'Full .dc specification text' },
      }),
    })
  }

  if (capabilities.draft) {
    tools.push({
      name: 'draft_from_api_doc',
      description: 'Use dc\'s built-in OpenAPI/OData drafter (POST /specifications/draft) on an uploaded API document.',
      input_schema: strictSchema({
        doc_id: { type: 'string', description: 'Uploaded OpenAPI or OData document ID' },
        resource: { ...NULLABLE_STR, description: 'Optional resource path to draft, or null to list resources' },
      }),
    })
  }

  if (capabilities.probe) {
    tools.push({
      name: 'probe_source',
      description: 'Execute a single safe live request through dc\'s engine (POST /specifications/probe) with AddressGuard, HostLimiters, CredentialStore, and Masking.',
      input_schema: strictSchema({
        specification: { type: 'string', description: 'Full validated .dc specification text' },
        function_name: { type: 'string', description: 'Target function name to probe' },
        arguments_json: { ...NULLABLE_STR, description: 'Optional JSON object string of arguments, or null' },
        parameters_json: { ...NULLABLE_STR, description: 'Optional JSON object string of parameters, or null' },
      }),
    })
  }

  return tools
}

function strArg(input: JsonObject, key: string): string | undefined {
  const v = input[key]
  return typeof v === 'string' && v.trim().length > 0 ? v : undefined
}

function parseJsonObjectArg(raw: string | undefined): Record<string, unknown> | undefined {
  if (!raw) return undefined
  const parsed: unknown = JSON.parse(raw)
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
    throw new Error('Expected a JSON object string')
  }
  return parsed as Record<string, unknown>
}

function toStringRecord(obj: Record<string, unknown> | undefined): Record<string, string> {
  if (!obj) return {}
  const out: Record<string, string> = {}
  for (const [k, v] of Object.entries(obj)) {
    if (v !== undefined && v !== null) out[k] = String(v)
  }
  return out
}

function summarizeHealth(
  health: Record<string, unknown>,
  includeConfigKeys: boolean,
  includeHistory: boolean,
): Record<string, unknown> {
  const out: Record<string, unknown> = {
    status: health['status'],
    hostStateStore: health['host-state-store'],
  }

  const activeWorkers: Record<string, unknown>[] = []
  for (const [key, val] of Object.entries(health)) {
    if (key.startsWith('worker-') && key !== 'worker-history' && val && typeof val === 'object') {
      activeWorkers.push(val as Record<string, unknown>)
    }
  }
  out['activeWorkers'] = activeWorkers

  if (includeHistory && Array.isArray(health['worker-history'])) {
    const history = (health['worker-history'] as Record<string, unknown>[]).slice(0, 10).map((entry) => {
      const failureCause = typeof entry['failure-cause'] === 'string'
        ? entry['failure-cause'].slice(0, 2500)
        : undefined
      return {
        workerId: entry['worker-id'],
        specificationId: entry['specificationId'],
        name: entry['name'],
        status: entry['status'],
        started: entry['started'],
        duration: entry['duration'],
        requestInfo: entry['request-info'],
        contentStream: entry['content-stream'],
        ...(failureCause ? { failureCause } : {}),
      }
    })
    out['workerHistory'] = history
  }

  if (includeConfigKeys) {
    out['configuredKeyNames'] = [...extractConfigKeyNames(health)].sort()
  }

  return out
}

export async function dispatchToolCall(
  name: string,
  input: JsonObject,
  ctx: ToolRunContext,
): Promise<ToolDispatchResult> {
  try {
    switch (name) {
      case 'get_language_feature': {
        const feature = strArg(input, 'feature')
        if (!feature) return { ok: false, summary: 'Missing feature name', output: JSON.stringify({ error: 'feature is required' }) }
        const result = await ctx.languageCache.queryFeature(
          ctx.bearerToken,
          feature,
          {
            version: strArg(input, 'version'),
            block: strArg(input, 'block'),
            word: strArg(input, 'word'),
            code: strArg(input, 'code'),
          },
          ctx.signal,
        )
        const filterLabel = strArg(input, 'word') ?? strArg(input, 'block') ?? strArg(input, 'code')
        return {
          ok: true,
          summary: filterLabel ? `Checked grammar ${feature} (${filterLabel})` : `Checked grammar ${feature}`,
          output: JSON.stringify(result),
        }
      }

      case 'lookup_diagnostic': {
        const code = strArg(input, 'code')
        if (!code) return { ok: false, summary: 'Missing diagnostic code', output: JSON.stringify({ error: 'code is required' }) }
        const info = await ctx.languageCache.lookupDiagnostic(ctx.bearerToken, code, ctx.signal)
        return {
          ok: true,
          summary: info ? `Looked up ${code} (${info.feature} ${info.version})` : `Code ${code} not in server catalog`,
          output: JSON.stringify(info ?? { found: false, code }),
        }
      }

      case 'read_dc_doc': {
        const doc = strArg(input, 'doc')
        if (!doc) return { ok: false, summary: 'Missing doc id', output: JSON.stringify({ error: 'doc is required' }) }
        const heading = strArg(input, 'heading')
        const res = ctx.kb.readDoc(doc, heading)
        return {
          ok: res.found,
          summary: heading ? `Read ${res.docId ?? doc} § ${heading}` : `Listed headings of ${res.docId ?? doc}`,
          output: JSON.stringify(res),
        }
      }

      case 'get_example_spec': {
        const nameArg = strArg(input, 'name') ?? 'list'
        if (nameArg.toLowerCase() === 'list') {
          const list = ctx.kb.listExamples()
          return {
            ok: true,
            summary: `Listed ${list.length} worked .dc examples`,
            output: JSON.stringify({ examples: list }),
          }
        }
        const ex = ctx.kb.getExample(nameArg)
        if (!ex) {
          return {
            ok: false,
            summary: `Example '${nameArg}' not found`,
            output: JSON.stringify({ found: false, available: ctx.kb.listExamples() }),
          }
        }
        return {
          ok: true,
          summary: `Loaded example ${ex.filename}`,
          output: JSON.stringify(ex),
        }
      }

      case 'inspect_uploaded_doc': {
        const docId = strArg(input, 'doc_id')
        if (!docId) return { ok: false, summary: 'Missing doc_id', output: JSON.stringify({ error: 'doc_id is required' }) }
        const res = ctx.docStore.inspect(docId, {
          query: strArg(input, 'query'),
          section: strArg(input, 'section'),
          maxChars: typeof input['max_chars'] === 'number' ? input['max_chars'] : undefined,
        })
        const ok = res['found'] === true
        return {
          ok,
          summary: ok ? `Inspected ${String(res['name'] ?? docId)}` : `Uploaded doc ${docId} not found`,
          output: fenceUntrusted('uploaded_doc', JSON.stringify(res)),
        }
      }

      case 'validate_spec': {
        const spec = strArg(input, 'specification')
        if (!spec) return { ok: false, summary: 'Empty specification', output: JSON.stringify({ error: 'specification is required' }) }
        const params = parseJsonObjectArg(strArg(input, 'parameters_json')) as
          | Record<string, string | number | boolean>
          | undefined
        const res = await ctx.dc.validateSpec(ctx.bearerToken, spec, params, ctx.signal)
        const enriched = await Promise.all(
          res.diagnostics.map(async (d) => {
            const info = await ctx.languageCache.lookupDiagnostic(ctx.bearerToken, d.code, ctx.signal).catch(() => null)
            return {
              ...d,
              ...(info ? { codeMeaning: info.meaning, feature: info.feature } : {}),
            }
          }),
        )
        const errors = enriched.filter((d) => d.severity === 'ERROR').length
        const warnings = enriched.filter((d) => d.severity !== 'ERROR').length
        return {
          ok: res.valid,
          summary: res.valid
            ? warnings > 0
              ? `Validated spec (valid, ${warnings} warning${warnings === 1 ? '' : 's'})`
              : 'Validated spec (0 errors)'
            : `Validation failed (${errors} error${errors === 1 ? '' : 's'})`,
          output: JSON.stringify({ valid: res.valid, diagnostics: enriched }),
        }
      }

      case 'dry_run_spec': {
        const spec = strArg(input, 'specification')
        const fnName = strArg(input, 'function_name')
        const status = typeof input['status'] === 'number' ? input['status'] : 200
        const body = typeof input['body'] === 'string' ? input['body'] : ''
        if (!spec || !fnName) {
          return { ok: false, summary: 'Missing specification or function_name', output: JSON.stringify({ error: 'specification and function_name are required' }) }
        }
        const headers = parseJsonObjectArg(strArg(input, 'headers_json')) as
          | Record<string, string | string[]>
          | undefined
        const args = parseJsonObjectArg(strArg(input, 'arguments_json')) as
          | Record<string, string | number | boolean | null>
          | undefined
        const params = parseJsonObjectArg(strArg(input, 'parameters_json')) as
          | Record<string, string | number | boolean>
          | undefined

        const res = await ctx.dc.dryRunSpec(
          ctx.bearerToken,
          {
            specification: spec,
            functionName: fnName,
            response: { status, headers, body },
            arguments: args,
            parameters: params,
          },
          ctx.signal,
        )
        const items = Array.isArray(res['items']) ? res['items'].length : 0
        const nextVal = res['next']
        const failure = typeof res['failure'] === 'string' ? res['failure'] : null
        return {
          ok: failure === null,
          summary: failure
            ? `Dry run '${fnName}' failed: ${failure.slice(0, 80)}`
            : `Dry run '${fnName}': ${items} item${items === 1 ? '' : 's'}${nextVal !== undefined && nextVal !== null ? `, next=${JSON.stringify(nextVal)}` : ''}`,
          output: fenceUntrusted('dry_run_result', JSON.stringify(res)),
        }
      }

      case 'format_spec': {
        const spec = strArg(input, 'specification')
        if (!spec) return { ok: false, summary: 'Empty specification', output: JSON.stringify({ error: 'specification is required' }) }
        const res = await ctx.dc.formatSpec(ctx.bearerToken, spec, ctx.signal)
        return {
          ok: res.available,
          summary: res.available ? 'Formatted specification' : 'Server does not expose /specifications/format',
          output: JSON.stringify(res),
        }
      }

      case 'draft_from_api_doc': {
        const docId = strArg(input, 'doc_id')
        if (!docId) return { ok: false, summary: 'Missing doc_id', output: JSON.stringify({ error: 'doc_id is required' }) }
        const doc = ctx.docStore.get(docId)
        if (!doc) return { ok: false, summary: `Uploaded doc ${docId} not found`, output: JSON.stringify({ error: 'document not found' }) }
        const res = await ctx.dc.draftSpec(
          ctx.bearerToken,
          { document: doc.content, filename: doc.name, resource: strArg(input, 'resource') },
          ctx.signal,
        )
        return {
          ok: res.available,
          summary: res.available ? `Drafted from ${doc.name}` : 'Server does not expose /specifications/draft',
          output: fenceUntrusted('draft_result', JSON.stringify(res)),
        }
      }

      case 'probe_source': {
        const spec = strArg(input, 'specification')
        const fnName = strArg(input, 'function_name')
        if (!spec || !fnName) return { ok: false, summary: 'Missing specification or function_name', output: JSON.stringify({ error: 'specification and function_name are required' }) }
        const res = await ctx.dc.probeSpec(
          ctx.bearerToken,
          {
            specification: spec,
            functionName: fnName,
            arguments: parseJsonObjectArg(strArg(input, 'arguments_json')) as
              | Record<string, string | number | boolean | null>
              | undefined,
            parameters: parseJsonObjectArg(strArg(input, 'parameters_json')) as
              | Record<string, string | number | boolean>
              | undefined,
          },
          ctx.signal,
        )
        return {
          ok: res.available,
          summary: res.available ? `Probed '${fnName}' via dc` : 'Server does not expose /specifications/probe',
          output: fenceUntrusted('probe_result', JSON.stringify(res)),
        }
      }

      case 'get_server_health': {
        const includeConfig = input['include_config_keys'] === true
        const includeHistory = input['include_history'] !== false
        const health = await ctx.dc.getHealth(
          ctx.bearerToken,
          { config: includeConfig },
          ctx.signal,
        )
        const summarized = summarizeHealth(health, includeConfig, includeHistory)
        return {
          ok: true,
          summary: `Read dc health (${String(health['status'] ?? 'unknown')})`,
          output: fenceUntrusted('dc_health', JSON.stringify(summarized)),
        }
      }

      case 'list_running_tasks': {
        const tasks = await ctx.dc.listTasks(ctx.bearerToken, ctx.signal)
        return {
          ok: true,
          summary: `${tasks.length} running task${tasks.length === 1 ? '' : 's'}`,
          output: JSON.stringify({ tasks }),
        }
      }

      case 'get_host_limits': {
        const host = strArg(input, 'host')
        const limits = await ctx.dc.getLimits(ctx.bearerToken, host, ctx.signal)
        return {
          ok: true,
          summary: host ? `Read limits for ${host}` : 'Read all host limits',
          output: JSON.stringify(limits),
        }
      }

      case 'propose_spec_edit': {
        const spec = strArg(input, 'specification')
        const title = strArg(input, 'title') ?? 'Proposed specification'
        const summary = strArg(input, 'summary') ?? ''
        const notes = Array.isArray(input['notes'])
          ? input['notes'].filter((n): n is string => typeof n === 'string')
          : []
        if (!spec) {
          return { ok: false, summary: 'Empty specification proposal', output: JSON.stringify({ error: 'specification is required' }) }
        }

        // Server-enforced quality gate: ALWAYS validate against dc and cross-check operator config keys!
        const validation = await ctx.dc.validateSpec(ctx.bearerToken, spec, undefined, ctx.signal)
        let configKeys: ReadonlySet<string> | undefined
        try {
          const health = await ctx.dc.getHealth(ctx.bearerToken, { config: true }, ctx.signal)
          configKeys = extractConfigKeyNames(health)
        } catch {
          configKeys = undefined
        }
        const operatorRequirements = analyzeOperatorRequirements(spec, configKeys)
        const errors = validation.diagnostics.filter((d) => d.severity === 'ERROR').length
        const warnings = validation.diagnostics.filter((d) => d.severity !== 'ERROR').length

        ctx.onProposal({
          kind: 'spec_edit',
          payload: {
            specification: spec,
            title,
            summary,
            valid: validation.valid,
            errorCount: errors,
            warningCount: warnings,
            diagnostics: validation.diagnostics.map((d) => ({
              severity: d.severity,
              code: d.code,
              line: d.line,
              column: d.column,
              message: d.message,
            })),
            operatorRequirements,
            notes,
          },
        })

        return {
          ok: validation.valid,
          summary: validation.valid
            ? `Proposed verified spec (${warnings} warnings)`
            : `Proposed spec has ${errors} validation error${errors === 1 ? '' : 's'}`,
          output: JSON.stringify({
            proposed: true,
            valid: validation.valid,
            errorCount: errors,
            warningCount: warnings,
            operatorRequirements,
            ...(validation.valid
              ? {}
              : {
                  hint: 'The proposed spec still has validation errors. Fix them and call propose_spec_edit again.',
                  diagnostics: validation.diagnostics,
                }),
          }),
        }
      }

      case 'propose_dry_run_fixture': {
        const fnName = strArg(input, 'function_name')
        const status = typeof input['status'] === 'number' ? input['status'] : 200
        const body = typeof input['body'] === 'string' ? input['body'] : ''
        const summary = strArg(input, 'summary') ?? 'Sample dry-run fixture'
        if (!fnName) {
          return { ok: false, summary: 'Missing function_name', output: JSON.stringify({ error: 'function_name is required' }) }
        }
        const headers = toStringRecord(parseJsonObjectArg(strArg(input, 'headers_json')))
        const args = toStringRecord(parseJsonObjectArg(strArg(input, 'arguments_json')))
        const params = toStringRecord(parseJsonObjectArg(strArg(input, 'parameters_json')))
        ctx.onProposal({
          kind: 'dry_run_fixture',
          payload: { functionName: fnName, status, headers, body, arguments: args, parameters: params, summary },
        })
        return {
          ok: true,
          summary: `Proposed dry-run fixture for '${fnName}'`,
          output: JSON.stringify({ proposed: true, functionName: fnName }),
        }
      }

      case 'propose_action': {
        const action = strArg(input, 'action') as UiActionProposal['payload']['action'] | undefined
        const label = strArg(input, 'label')
        const reason = strArg(input, 'reason') ?? ''
        const target = strArg(input, 'target') ?? ''
        const limit = typeof input['limit'] === 'number' ? input['limit'] : undefined
        if (!action || !label) {
          return { ok: false, summary: 'Missing action or label', output: JSON.stringify({ error: 'action and label are required' }) }
        }
        ctx.onProposal({
          kind: 'action',
          payload: { action, label, reason, target, ...(limit !== undefined ? { limit } : {}) },
        })
        return {
          ok: true,
          summary: `Proposed action: ${label}`,
          output: JSON.stringify({ proposed: true, action, label }),
        }
      }

      default:
        return {
          ok: false,
          summary: `Unknown tool '${name}'`,
          output: JSON.stringify({ error: `Unknown tool '${name}'` }),
        }
    }
  } catch (err) {
    const message = err instanceof Error ? err.message : String(err)
    return {
      ok: false,
      summary: `${name} failed: ${message.slice(0, 80)}`,
      output: JSON.stringify({ error: message }),
    }
  }
}
