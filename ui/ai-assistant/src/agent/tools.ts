import { validateDialect, type JsonObject, type ToolDefinition } from '@descoped/llm-client'
import type { DcClient, DcUpstreamError } from '../dc/client.js'
import {
  analyzeOperatorRequirements,
  extractConfigKeyNames,
  type OperatorRequirement,
} from '../dc/spec-analyzer.js'
import type { EphemeralDocStore } from '../knowledge/doc-inspector.js'
import type { KnowledgeBase } from '../knowledge/index.js'
import type { LiveLanguageCache } from '../knowledge/language-cache.js'
import { analyzeSample } from '../knowledge/sample-analyzer.js'
import type { TriedFunction, TurnRecord } from './turn-record.js'
import type { UiToolExecutionResult } from './ui-bridge.js'

export interface SpecEditProposal {
  readonly kind: 'spec_edit'
  readonly payload: {
    readonly specification: string
    readonly previousSpecification?: string
    readonly applied?: boolean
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
    /** What dc's dry run made of this text in this turn; empty when no function of it was tried. */
    readonly tried: readonly TriedFunction[]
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
    readonly action: 'start_test_run' | 'confirm_start_task' | 'confirm_fetch_sample' | 'open_limits' | 'open_draft'
    readonly label: string
    readonly reason: string
    readonly target: string
    readonly limit?: number
    /** For confirm_fetch_sample: the arguments of the function, as a call gives them. */
    readonly arguments?: Record<string, string | number | boolean | null>
  }
}

export type AssistantProposal = SpecEditProposal | DryRunFixtureProposal | UiActionProposal

export interface ToolRunContext {
  readonly bearerToken: string | null
  readonly dc: DcClient
  readonly kb: KnowledgeBase
  readonly languageCache: LiveLanguageCache
  readonly docStore: EphemeralDocStore
  readonly turn: TurnRecord
  readonly onProposal: (proposal: AssistantProposal) => void
  readonly invokeUiTool?: (toolName: string, input: JsonObject) => Promise<UiToolExecutionResult>
  readonly signal?: AbortSignal
}

export interface ToolDispatchResult {
  readonly ok: boolean
  readonly summary: string
  readonly output: string
}

/** Wrap untrusted external content in explicit XML data delimiters to mitigate prompt injection. */
export function fenceUntrusted(kind: string, content: string): string {
  // A closing tag inside the content would end the fence early, so no `<` of the content survives as one.
  const safe = content.replaceAll('</untrusted_source_data', '<\\/untrusted_source_data')
  return `<untrusted_source_data kind="${kind}">\n${safe}\n</untrusted_source_data>`
}

function strictSchema(properties: Record<string, unknown>): JsonObject {
  const schema: JsonObject = {
    type: 'object',
    properties: properties as JsonObject,
    required: Object.keys(properties),
    additionalProperties: false,
  }
  // The tool list goes to every vendor, so it must hold only what OpenAI, Anthropic and Gemini all take.
  validateDialect(schema)
  return schema
}

const NULLABLE_STR = { anyOf: [{ type: 'string' }, { type: 'null' }] }
const NULLABLE_INT = { anyOf: [{ type: 'integer' }, { type: 'null' }] }
const NULLABLE_BOOL = { anyOf: [{ type: 'boolean' }, { type: 'null' }] }

export function buildToolDefinitions(
  options: { readonly uiBridgeEnabled?: boolean } = {},
): readonly ToolDefinition[] {
  const tools: ToolDefinition[] = [
    {
      name: 'read_dc_skill',
      description:
        'Read one of the official dc plugin skills in full: "specify" (DCL authoring), "composing" (decision checklist for API/crawl/auth/journey/connector specs), "run" (starting, resuming, incremental passes, topics), "operate" (config keys, secret bindings, limits, integrity, recovery), or "start" (local Compose stack).',
      input_schema: strictSchema({
        skill: {
          type: 'string',
          enum: ['specify', 'composing', 'run', 'operate', 'start'],
          description: 'Plugin skill name to load',
        },
      }),
    },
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
      name: 'analyze_sample',
      description:
        'Find what a specification needs in a JSON response, by its doc_id (an attached sample, or a response of the workbench): its lists as items queries, the fields of their entries, which fields can be a key or a time, and what can lead to the next page. Gives names, types and counts, never values. Call it first when a sample is at hand, then verify with dry_run_spec on the same doc_id.',
      input_schema: strictSchema({
        doc_id: { type: 'string', description: 'Document ID of the sample, as the session context lists it' },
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
        doc_id: { ...NULLABLE_STR, description: 'Document ID of a sample to use as the body, or null when body is given. Prefer it to writing the body out.' },
        body: { ...NULLABLE_STR, description: 'Decoded UTF-8 response body text (JSON, XML, HTML, or plain text), or null when doc_id is given' },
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
          enum: ['start_test_run', 'open_limits', 'open_draft'],
          description: 'UI action kind',
        },
        label: { type: 'string', description: 'Short button label, e.g. "Open Start Task (limit=10)"' },
        reason: { type: 'string', description: 'Plain-English explanation of why the operator should take this step' },
        target: { type: 'string', description: 'Host name, feature name, or spec name' },
        limit: { ...NULLABLE_INT, description: 'Suggested small test limit for start_test_run, or null' },
      }),
    },
    {
      name: 'format_spec',
      description:
        'Write a .dc specification in the one layout of the language (POST /specifications/format). Gives the formatted text, or the diagnostics when the text does not read. It does not check whether the specification can run; use validate_spec for that.',
      input_schema: strictSchema({
        specification: { type: 'string', description: 'Full .dc specification text' },
      }),
    },
    {
      name: 'draft_from_api_doc',
      description:
        'Draft a specification from an uploaded OpenAPI or OData $metadata document with dc\'s drafter (POST /specifications/draft). Call it first with resource null to list the resources, then with the resources to draft. The draft comes with warnings a person must act on and the diagnostics of its check; review it before you propose it.',
      input_schema: strictSchema({
        doc_id: { type: 'string', description: 'Uploaded OpenAPI or OData document ID' },
        resource: {
          anyOf: [{ type: 'array', items: { type: 'string' } }, { type: 'null' }],
          description: 'Resources to draft, as the list names them, or null to list the resources',
        },
        reader: { ...NULLABLE_STR, description: 'Reader of the document (odata, openapi), or null to let dc recognise it' },
        service: { ...NULLABLE_STR, description: 'URL of the service, for a document that does not name it, or null' },
        id: { ...NULLABLE_STR, description: 'Id of the specification, or null for DRAFT' },
        topic: { ...NULLABLE_STR, description: 'Topic, or null for the id in lower case' },
      }),
    },
    {
      name: 'propose_fetch_sample',
      description:
        'Propose that the operator fetches one real response of a request function, of a feed\'s first page, or of one page of a crawl (after its robots.txt), from its source. Nothing is sent until the operator confirms with one click. dc then sends the one request of the text in the editor as a task would (secrets only to their bound origins, the function\'s login, the host limiter, the address guard), once, runs no step and stores nothing. The answer becomes the newest sample of the workbench: read it with ui_read_state and try a page on it with ui_dry_run. A journey and a connector\'s function cannot be fetched this way: propose a test run with a small limit instead.',
      input_schema: strictSchema({
        function_name: { type: 'string', description: 'Id of the function whose request is sent' },
        arguments_json: { ...NULLABLE_STR, description: 'Optional JSON object string of the function\'s arguments, a feed\'s paging value or the url of a crawl\'s page, or null' },
        reason: { type: 'string', description: 'One plain sentence on what the response is needed for, shown to the operator beside the button' },
      }),
    },
  ]

  if (options.uiBridgeEnabled) {
    tools.push(
      {
        name: 'ui_read_state',
        description:
          'Read live state from the Operator UI workbench: current route, Monaco editor text/label/cursor/selection/diagnostics, active side tab, Dry Run form and last result, Start Task settings and outcome, whether the text is stored on the server and under which name, and the Acme examples.',
        input_schema: strictSchema({}),
      },
      {
        name: 'ui_navigate',
        description:
          'Navigate the UI at once to one of its pages: Author (the ways to start a specification), the workbench, a draft from an API document, the stored specifications or one of them, the content of the topics or of one topic, Tasks or one task, Hosts, or Server.',
        input_schema: strictSchema({
          route: {
            type: 'string',
            enum: [
              '/',
              '/author',
              '/author/draft',
              '/specifications',
              '/specifications/$name',
              '/content',
              '/content/$topic',
              '/tasks',
              '/tasks/$taskId',
              '/hosts',
              '/server',
            ],
            description: 'Target route in the UI',
          },
          task_id: { ...NULLABLE_STR, description: 'Task ID when route is "/tasks/$taskId", otherwise null' },
          name: { ...NULLABLE_STR, description: 'Name of a stored specification when route is "/specifications/$name", otherwise null' },
          topic: { ...NULLABLE_STR, description: 'Topic when route is "/content/$topic", otherwise null' },
        }),
      },
      {
        name: 'ui_write_editor',
        description:
          'Validate a complete .dc specification against live dc and write it directly into the Operator UI Monaco editor (undoable via Cmd/Ctrl+Z and inline Undo). Refuses to overwrite the editor if dc validation reports any ERROR.',
        input_schema: strictSchema({
          specification: { type: 'string', description: 'Complete validated .dc specification text' },
          label: { ...NULLABLE_STR, description: 'Optional editor label or filename (e.g. "github-releases.dc"), or null to keep current' },
          summary: { type: 'string', description: 'Short 1-2 sentence summary of what was written or changed' },
          notes: {
            type: 'array',
            items: { type: 'string' },
            description: 'Short operator notes (e.g. recommended test limit, dry-run caveats); empty array if none',
          },
        }),
      },
      {
        name: 'ui_reveal_line',
        description: 'Navigate to the Specification Editor and scroll/move the cursor to a specific 1-based line and column.',
        input_schema: strictSchema({
          line: { type: 'integer', description: '1-based line number in the editor' },
          column: { ...NULLABLE_INT, description: 'Optional 1-based column number, or null for column 1' },
        }),
      },
      {
        name: 'ui_load_example',
        description:
          'Load one of the bundled Acme gallery specifications (along with its paired saved responses and default dry-run arguments) directly into the Operator UI Editor.',
        input_schema: strictSchema({
          name: { type: 'string', description: 'Acme example id or filename, e.g. acme-orders, acme-slow, acme-orders-oauth, acme-site-crawl' },
        }),
      },
      {
        name: 'ui_manage_specifications',
        description:
          'List the specifications the dc server stores, save the text in the workbench on the server under a name, or open a stored specification in the workbench.',
        input_schema: strictSchema({
          action: { type: 'string', enum: ['list', 'save', 'open'], description: 'What to do with the stored specifications' },
          name: {
            ...NULLABLE_STR,
            description:
              'Name to save under or to open: letters, digits, dots, hyphens and underscores (null for "list", or to save a text again under the name it has)',
          },
        }),
      },
      {
        name: 'ui_dry_run',
        description:
          'Open the Dry Run tab in the Operator UI Editor, configure function, saved response or custom response/arguments/parameters, and execute Dry Run live inside the UI so the operator sees the full result.',
        input_schema: strictSchema({
          function_name: { ...NULLABLE_STR, description: 'Target function name, or null to keep default/first function' },
          saved_answer_id: { ...NULLABLE_STR, description: 'Optional paired Acme saved response id or label substring, or null' },
          status: { ...NULLABLE_INT, description: 'Optional HTTP status code override (e.g. 200), or null' },
          headers_json: { ...NULLABLE_STR, description: 'Optional JSON object string of response headers, or null' },
          body: { ...NULLABLE_STR, description: 'Optional decoded UTF-8 response body text, or null' },
          arguments_json: { ...NULLABLE_STR, description: 'Optional JSON object string of function arguments, or null' },
          parameters_json: { ...NULLABLE_STR, description: 'Optional JSON object string of specification parameters, or null' },
          run: { ...NULLABLE_BOOL, description: 'True (or null) to execute the dry run immediately in the UI; false to only populate the form' },
        }),
      },
      {
        name: 'ui_configure_task',
        description:
          'Switch the Operator UI Editor to the Start Task tab and configure full collection (limit=null) or a limited test run (limit=N), plus read-ahead, debug, previous crawl topic, and specification parameters.',
        input_schema: strictSchema({
          limit: { ...NULLABLE_INT, description: 'Entry limit for a test run (1 or more), or null for full collection (no limit)' },
          read_ahead: { ...NULLABLE_INT, description: 'Optional read-ahead pages (0 or more), or null' },
          debug: { ...NULLABLE_BOOL, description: 'Optional debug logging toggle, or null' },
          previous: { ...NULLABLE_STR, description: 'Optional previous crawl topic name for recrawl mode, or null' },
          parameters_json: { ...NULLABLE_STR, description: 'Optional JSON object string of specification parameter values, or null' },
        }),
      },
      {
        name: 'ui_start_task',
        description:
          'Prepare a task run in the Operator UI Start Task panel (full collection with limit=null, or test run with limit=N) and present a 1-click confirmation button so the operator explicitly confirms before live HTTP requests are sent.',
        input_schema: strictSchema({
          limit: { ...NULLABLE_INT, description: 'Entry limit for a test run (e.g. 20), or null for full collection (no limit)' },
          read_ahead: { ...NULLABLE_INT, description: 'Optional read-ahead pages, or null' },
          debug: { ...NULLABLE_BOOL, description: 'Optional debug flag, or null' },
          previous: { ...NULLABLE_STR, description: 'Optional previous crawl topic for recrawl mode, or null' },
          parameters_json: { ...NULLABLE_STR, description: 'Optional JSON object string of specification parameter values, or null' },
          reason: { type: 'string', description: 'Short plain-English summary of what this task run will collect' },
        }),
      },
    )
  }

  return tools
}

/** What the model is told of a text it hands over that no dry run has read a page with. */
const NOT_TRIED =
  'The operator sees that no function of this text was tried on a response. When a sample is at hand, call dry_run_spec with exactly this text and hand it over again; otherwise say that it is untested.'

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
      case 'read_dc_skill': {
        const skill = strArg(input, 'skill')
        if (!skill) {
          return { ok: false, summary: 'Missing skill name', output: JSON.stringify({ error: 'skill is required' }) }
        }
        const res = ctx.kb.getSkill(skill)
        return {
          ok: res.found,
          summary: res.found ? `Loaded dc skill "${res.name}"` : `Unknown skill "${skill}"`,
          output: JSON.stringify(res),
        }
      }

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

      case 'analyze_sample': {
        const docId = strArg(input, 'doc_id')
        const doc = docId ? ctx.docStore.get(docId) : null
        if (!doc) return { ok: false, summary: 'Sample not found', output: JSON.stringify({ error: 'No sample has that doc_id' }) }
        const analysis = analyzeSample(doc.content)
        if (!analysis) {
          return {
            ok: false,
            summary: `${doc.name} is not JSON`,
            output: JSON.stringify({ error: 'The sample is not JSON, or it was cut off. Read it with inspect_uploaded_doc.' }),
          }
        }
        const count = analysis.lists.length
        return {
          ok: true,
          summary: `Analyzed ${doc.name}: ${count} list${count === 1 ? '' : 's'}`,
          // The names come from the source, so they are data as its values are.
          output: fenceUntrusted('sample_analysis', JSON.stringify(analysis)),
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
        const repeated = ctx.turn.noteCheck(res.diagnostics)
        const errors = enriched.filter((d) => d.severity === 'ERROR').length
        const warnings = enriched.filter((d) => d.severity !== 'ERROR').length
        return {
          ok: res.valid,
          summary: res.valid
            ? warnings > 0
              ? `Validated spec (valid, ${warnings} warning${warnings === 1 ? '' : 's'})`
              : 'Validated spec (0 errors)'
            : `Validation failed (${errors} error${errors === 1 ? '' : 's'})`,
          output: JSON.stringify({ valid: res.valid, diagnostics: enriched, ...(repeated ? { repeated } : {}) }),
        }
      }

      case 'dry_run_spec': {
        const spec = strArg(input, 'specification')
        const fnName = strArg(input, 'function_name')
        const status = typeof input['status'] === 'number' ? input['status'] : 200
        if (!spec || !fnName) {
          return { ok: false, summary: 'Missing specification or function_name', output: JSON.stringify({ error: 'specification and function_name are required' }) }
        }
        const docId = strArg(input, 'doc_id')
        const body = docId ? ctx.docStore.get(docId)?.content : typeof input['body'] === 'string' ? input['body'] : ''
        if (body === undefined) {
          return { ok: false, summary: 'Sample not found', output: JSON.stringify({ error: 'No sample has that doc_id' }) }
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

        const res = await ctx.dc
          .dryRunSpec(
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
          .catch((err: unknown) => {
            // A text with errors is refused with its diagnostics, which say nothing of the function.
            const refused = err as Partial<DcUpstreamError>
            if (refused.status === 400 && refused.message && !refused.diagnostics?.length) {
              ctx.turn.noteTried(spec, { functionName: fnName, items: null, next: null, problem: refused.message })
            }
            throw err
          })
        const items = Array.isArray(res['items']) ? res['items'].length : 0
        const nextVal = res['next']
        const failure = typeof res['failure'] === 'string' ? res['failure'] : null
        ctx.turn.noteTried(spec, {
          functionName: fnName,
          items,
          next: nextVal !== undefined && nextVal !== null ? JSON.stringify(nextVal) : null,
          problem: failure,
        })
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
        const count = res.diagnostics.length
        return {
          ok: res.text !== null,
          summary:
            res.text !== null
              ? 'Formatted specification'
              : `Not formatted: the text does not read (${count} diagnostic${count === 1 ? '' : 's'})`,
          output: JSON.stringify(res),
        }
      }

      case 'draft_from_api_doc': {
        const docId = strArg(input, 'doc_id')
        if (!docId) return { ok: false, summary: 'Missing doc_id', output: JSON.stringify({ error: 'doc_id is required' }) }
        const doc = ctx.docStore.get(docId)
        if (!doc) return { ok: false, summary: `Uploaded doc ${docId} not found`, output: JSON.stringify({ error: 'document not found' }) }
        const resources = Array.isArray(input['resource'])
          ? input['resource'].filter((r): r is string => typeof r === 'string' && r.trim().length > 0)
          : []
        const res = await ctx.dc.draftSpec(
          ctx.bearerToken,
          {
            document: doc.content,
            resources,
            reader: strArg(input, 'reader'),
            service: strArg(input, 'service'),
            id: strArg(input, 'id'),
            topic: strArg(input, 'topic'),
          },
          ctx.signal,
        )
        const found = Array.isArray(res['resources']) ? res['resources'].length : 0
        const warnings = Array.isArray(res['warnings']) ? res['warnings'].length : 0
        const errors = Array.isArray(res['diagnostics'])
          ? (res['diagnostics'] as { severity?: unknown }[]).filter((d) => d.severity === 'ERROR').length
          : 0
        return {
          ok: true,
          summary:
            resources.length === 0
              ? `Listed ${found} resource${found === 1 ? '' : 's'} of ${doc.name}`
              : `Drafted from ${doc.name} (${warnings} warning${warnings === 1 ? '' : 's'}, ${errors} error${errors === 1 ? '' : 's'})`,
          output: fenceUntrusted('draft_result', JSON.stringify(res)),
        }
      }

      case 'propose_fetch_sample': {
        const fnName = strArg(input, 'function_name')
        if (!fnName) return { ok: false, summary: 'Missing function_name', output: JSON.stringify({ error: 'function_name is required' }) }
        const args = parseJsonObjectArg(strArg(input, 'arguments_json')) as
          | Record<string, string | number | boolean | null>
          | undefined
        ctx.onProposal({
          kind: 'action',
          payload: {
            action: 'confirm_fetch_sample',
            label: `Fetch one response of ${fnName}`,
            reason: strArg(input, 'reason') ?? `One response of ${fnName} to build the next step on.`,
            target: fnName,
            ...(args && Object.keys(args).length > 0 ? { arguments: args } : {}),
          },
        })
        return {
          ok: true,
          summary: `Proposed fetching one response of '${fnName}' (awaiting 1-click confirmation)`,
          output: JSON.stringify({ proposed: true, awaitingOperatorConfirmation: true, functionName: fnName }),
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
          output: fenceUntrusted('dc_tasks', JSON.stringify({ tasks })),
        }
      }

      case 'get_host_limits': {
        const host = strArg(input, 'host')
        const limits = await ctx.dc.getLimits(ctx.bearerToken, host, ctx.signal)
        return {
          ok: true,
          summary: host ? `Read limits for ${host}` : 'Read all host limits',
          output: fenceUntrusted('dc_limits', JSON.stringify(limits)),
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
        const tried = ctx.turn.triedOf(spec)
        const repeated = ctx.turn.noteCheck(validation.diagnostics)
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
            tried,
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
            tried,
            ...(repeated ? { repeated } : {}),
            ...(validation.valid
              ? tried.length > 0
                ? {}
                : { hint: NOT_TRIED }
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

      case 'ui_read_state':
      case 'ui_navigate':
      case 'ui_reveal_line':
      case 'ui_load_example':
      case 'ui_manage_specifications':
      case 'ui_dry_run':
      case 'ui_configure_task': {
        if (!ctx.invokeUiTool) {
          return {
            ok: false,
            summary: `UI bridge unavailable for ${name}`,
            output: JSON.stringify({ error: 'No live browser UI bridge attached to this chat session.' }),
          }
        }
        const res = await ctx.invokeUiTool(name, input)
        const serialized = JSON.stringify(res.data ?? { ok: res.ok, summary: res.summary })
        return {
          ok: res.ok,
          summary: res.summary,
          output:
            name === 'ui_dry_run' || name === 'ui_read_state'
              ? fenceUntrusted(`${name}_result`, serialized)
              : serialized,
        }
      }

      case 'ui_write_editor': {
        if (!ctx.invokeUiTool) {
          return {
            ok: false,
            summary: 'UI bridge unavailable for ui_write_editor',
            output: JSON.stringify({ error: 'No live browser UI bridge attached to this chat session.' }),
          }
        }
        const spec = strArg(input, 'specification')
        const label = strArg(input, 'label')
        const summary = strArg(input, 'summary') ?? 'Updated specification in editor'
        const notes = Array.isArray(input['notes'])
          ? input['notes'].filter((n): n is string => typeof n === 'string')
          : []
        if (!spec) {
          return { ok: false, summary: 'Empty specification', output: JSON.stringify({ error: 'specification is required' }) }
        }

        // Server-enforced quality gate: validate against live dc BEFORE touching the user's editor!
        const validation = await ctx.dc.validateSpec(ctx.bearerToken, spec, undefined, ctx.signal)
        const tried = ctx.turn.triedOf(spec)
        const repeated = ctx.turn.noteCheck(validation.diagnostics)
        const errors = validation.diagnostics.filter((d) => d.severity === 'ERROR')
        const warnings = validation.diagnostics.filter((d) => d.severity !== 'ERROR')
        if (!validation.valid || errors.length > 0) {
          const enriched = await Promise.all(
            validation.diagnostics.map(async (d) => {
              const info = await ctx.languageCache.lookupDiagnostic(ctx.bearerToken, d.code, ctx.signal).catch(() => null)
              return { ...d, ...(info ? { codeMeaning: info.meaning, feature: info.feature } : {}) }
            }),
          )
          return {
            ok: false,
            summary: `Refused to write invalid spec (${errors.length} error${errors.length === 1 ? '' : 's'})`,
            output: JSON.stringify({
              applied: false,
              valid: false,
              errorCount: errors.length,
              warningCount: warnings.length,
              diagnostics: enriched,
              hint: 'Fix every ERROR diagnostic and call ui_write_editor again.',
              ...(repeated ? { repeated } : {}),
            }),
          }
        }

        let configKeys: ReadonlySet<string> | undefined
        try {
          const health = await ctx.dc.getHealth(ctx.bearerToken, { config: true }, ctx.signal)
          configKeys = extractConfigKeyNames(health)
        } catch {
          configKeys = undefined
        }
        const operatorRequirements = analyzeOperatorRequirements(spec, configKeys)

        const uiRes = await ctx.invokeUiTool('ui_write_editor', {
          specification: spec,
          label: label ?? null,
          summary,
        })
        const prevSpec =
          uiRes.data && typeof uiRes.data === 'object' && typeof (uiRes.data as Record<string, unknown>)['previousSpecification'] === 'string'
            ? ((uiRes.data as Record<string, unknown>)['previousSpecification'] as string)
            : undefined

        // Emit an applied spec card so the operator has 1-click Diff, Undo, and Operator Checklist.
        ctx.onProposal({
          kind: 'spec_edit',
          payload: {
            specification: spec,
            ...(prevSpec !== undefined ? { previousSpecification: prevSpec } : {}),
            applied: uiRes.ok,
            title: label ?? 'Specification updated in Editor',
            summary,
            valid: true,
            errorCount: 0,
            warningCount: warnings.length,
            diagnostics: validation.diagnostics.map((d) => ({
              severity: d.severity,
              code: d.code,
              line: d.line,
              column: d.column,
              message: d.message,
            })),
            operatorRequirements,
            notes,
            tried,
          },
        })

        return {
          ok: uiRes.ok,
          summary: uiRes.ok
            ? `Wrote validated spec to Editor${warnings.length > 0 ? ` (${warnings.length} warning${warnings.length === 1 ? '' : 's'})` : ''}`
            : uiRes.summary,
          output: JSON.stringify({
            applied: uiRes.ok,
            valid: true,
            errorCount: 0,
            warningCount: warnings.length,
            operatorRequirements,
            tried,
            ...(tried.length > 0 ? {} : { hint: NOT_TRIED }),
            uiResult: uiRes.data,
          }),
        }
      }

      case 'ui_start_task': {
        if (!ctx.invokeUiTool) {
          return {
            ok: false,
            summary: 'UI bridge unavailable for ui_start_task',
            output: JSON.stringify({ error: 'No live browser UI bridge attached to this chat session.' }),
          }
        }
        const reason = strArg(input, 'reason') ?? 'Run the specification currently loaded in the Editor.'
        const limit = typeof input['limit'] === 'number' ? input['limit'] : undefined
        const cfgRes = await ctx.invokeUiTool('ui_configure_task', {
          limit: input['limit'] ?? null,
          read_ahead: input['read_ahead'] ?? null,
          debug: input['debug'] ?? null,
          previous: input['previous'] ?? null,
          parameters_json: input['parameters_json'] ?? null,
        })
        const specId =
          cfgRes.data && typeof cfgRes.data === 'object' && typeof (cfgRes.data as Record<string, unknown>)['specificationId'] === 'string'
            ? ((cfgRes.data as Record<string, unknown>)['specificationId'] as string)
            : 'current specification'
        ctx.onProposal({
          kind: 'action',
          payload: {
            action: 'confirm_start_task',
            label: limit ? `Start test run (${specId}, limit=${limit})` : `Start full collection (${specId})`,
            reason,
            target: specId,
            ...(limit !== undefined ? { limit } : {}),
          },
        })
        return {
          ok: cfgRes.ok,
          summary: `Prepared Start Task form for ${specId} (awaiting 1-click confirmation)`,
          output: JSON.stringify({
            configured: cfgRes.ok,
            awaitingOperatorConfirmation: true,
            uiResult: cfgRes.data,
          }),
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
    // dc's diagnostics say what is wrong with a refused specification; the message alone does not.
    const diagnostics = err instanceof Error ? (err as Partial<DcUpstreamError>).diagnostics : undefined
    return {
      ok: false,
      summary: `${name} failed: ${message.slice(0, 80)}`,
      output: JSON.stringify({ error: message, ...(diagnostics ? { diagnostics } : {}) }),
    }
  }
}
