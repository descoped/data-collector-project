import http, { type IncomingMessage, type ServerResponse } from 'node:http'
import type { ReasoningEffort } from '@descoped/llm-client'
import {
  runAgentChatTurn,
  type AgentLoopDeps,
  type ChatContextSnapshot,
  type IncomingChatTurn,
} from '../agent/loop.js'
import { UiToolBroker } from '../agent/ui-bridge.js'
import { verifyDcAuth } from './auth.js'
import { openSseStream } from './sse.js'

const MAX_REQUEST_BYTES = 18 * 1024 * 1024

function sendJson(res: ServerResponse, status: number, body: unknown): void {
  const payload = JSON.stringify(body)
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Cache-Control': 'no-store',
    'Content-Length': Buffer.byteLength(payload),
  })
  res.end(payload)
}

function readJsonBody(req: IncomingMessage, maxBytes: number): Promise<unknown> {
  return new Promise((resolve, reject) => {
    const chunks: Buffer[] = []
    let total = 0

    req.on('data', (chunk: Buffer) => {
      total += chunk.length
      if (total > maxBytes) {
        reject(Object.assign(new Error('Request body exceeds size limit'), { status: 413 }))
        req.destroy()
        return
      }
      chunks.push(chunk)
    })
    req.on('end', () => {
      try {
        const text = Buffer.concat(chunks).toString('utf8')
        resolve(text.length > 0 ? JSON.parse(text) : {})
      } catch {
        reject(Object.assign(new Error('Invalid JSON body'), { status: 400 }))
      }
    })
    req.on('error', reject)
  })
}

function parseChatRequestBody(raw: unknown): {
  model?: string
  reasoning?: ReasoningEffort
  turns: IncomingChatTurn[]
  context?: ChatContextSnapshot
  uiBridge: boolean
} {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) {
    throw Object.assign(new Error('Request body must be a JSON object'), { status: 400 })
  }
  const obj = raw as Record<string, unknown>
  const rawTurns = obj['turns']
  if (!Array.isArray(rawTurns) || rawTurns.length === 0) {
    throw Object.assign(new Error('turns must be a non-empty array'), { status: 400 })
  }
  const turns: IncomingChatTurn[] = []
  for (const item of rawTurns) {
    if (!item || typeof item !== 'object') {
      throw Object.assign(new Error('Each turn must be an object'), { status: 400 })
    }
    const t = item as Record<string, unknown>
    if (t['role'] !== 'user' && t['role'] !== 'assistant') {
      throw Object.assign(new Error('Turn role must be user or assistant'), { status: 400 })
    }
    if (typeof t['text'] !== 'string') {
      throw Object.assign(new Error('Turn text must be a string'), { status: 400 })
    }
    turns.push({ role: t['role'], text: t['text'] })
  }
  if (turns[turns.length - 1]?.role !== 'user') {
    throw Object.assign(new Error('The last turn must have role "user"'), { status: 400 })
  }

  const model = typeof obj['model'] === 'string' && obj['model'].trim() ? obj['model'].trim() : undefined
  const reasoning =
    typeof obj['reasoning'] === 'string' &&
    ['none', 'minimal', 'low', 'medium', 'high'].includes(obj['reasoning'])
      ? (obj['reasoning'] as ReasoningEffort)
      : undefined

  const context =
    obj['context'] && typeof obj['context'] === 'object' && !Array.isArray(obj['context'])
      ? (obj['context'] as ChatContextSnapshot)
      : undefined

  const uiBridge = obj['uiBridge'] === true

  return { model, reasoning, turns, context, uiBridge }
}

export function createAssistantHttpServer(deps: AgentLoopDeps): http.Server {
  const effectiveDeps: AgentLoopDeps = deps.uiBroker
    ? deps
    : { ...deps, uiBroker: new UiToolBroker() }
  return http.createServer((req, res) => {
    void handleRequest(req, res, effectiveDeps).catch((err: unknown) => {
      if (res.headersSent) {
        if (!res.writableEnded) res.end()
        return
      }
      const status =
        err && typeof err === 'object' && 'status' in err && typeof err.status === 'number'
          ? err.status
          : 500
      const message = err instanceof Error ? err.message : 'Internal server error'
      sendJson(res, status, { message })
    })
  })
}

async function handleRequest(
  req: IncomingMessage,
  res: ServerResponse,
  deps: AgentLoopDeps,
): Promise<void> {
  const url = new URL(req.url ?? '/', 'http://localhost')
  const pathname = url.pathname
  const method = (req.method ?? 'GET').toUpperCase()

  // Unauthenticated liveness probe for container healthchecks only (zero provider/secret disclosure).
  if (method === 'GET' && pathname === '/ai/ping') {
    sendJson(res, 200, { status: 'ok' })
    return
  }

  // Every other /ai/* endpoint delegates auth verification to dc via GET /ping.
  const auth = await verifyDcAuth(req, deps.dc)
  if (!auth.authorized) {
    res.setHeader('WWW-Authenticate', 'Bearer realm="data-collector"')
    sendJson(res, 401, { message: 'Valid dc bearer token required.' })
    return
  }
  const token = auth.bearerToken

  if (method === 'GET' && pathname === '/ai/health') {
    const dcCapabilities = await deps.dc.probeCapabilities(token)
    const providers = deps.registry.listPublicProviders()
    const models = deps.registry.listPublicModels()
    sendJson(res, 200, {
      status: providers.length > 0 ? 'UP' : 'UNCONFIGURED',
      configured: providers.length > 0,
      providers,
      models,
      defaultModel: deps.registry.defaultModel,
      defaultReasoning: deps.registry.defaultReasoning,
      skills: deps.kb.listSkills(),
      uiBridge: true,
      dcCapabilities,
    })
    return
  }

  if (method === 'POST' && pathname === '/ai/tool-result') {
    const body = await readJsonBody(req, MAX_REQUEST_BYTES)
    if (!body || typeof body !== 'object' || Array.isArray(body)) {
      sendJson(res, 400, { message: 'Expected JSON object { callId, requestId, ok, summary, data }' })
      return
    }
    const obj = body as Record<string, unknown>
    const callId = typeof obj['callId'] === 'string' ? obj['callId'] : ''
    const requestId = typeof obj['requestId'] === 'string' ? obj['requestId'] : ''
    const ok = obj['ok'] === true
    const summary = typeof obj['summary'] === 'string' ? obj['summary'] : ok ? 'UI action completed' : 'UI action failed'
    if (!callId || !requestId) {
      sendJson(res, 400, { message: 'callId and requestId are required' })
      return
    }
    const matched = deps.uiBroker?.completeCall(callId, requestId, { ok, summary, data: obj['data'] }) ?? false
    sendJson(res, matched ? 200 : 404, { accepted: matched })
    return
  }

  if (method === 'POST' && pathname === '/ai/docs') {
    const body = await readJsonBody(req, MAX_REQUEST_BYTES)
    if (!body || typeof body !== 'object' || Array.isArray(body)) {
      sendJson(res, 400, { message: 'Expected JSON object { name, content }' })
      return
    }
    const obj = body as Record<string, unknown>
    const name = typeof obj['name'] === 'string' ? obj['name'] : 'document.txt'
    const content = typeof obj['content'] === 'string' ? obj['content'] : ''
    try {
      const meta = deps.docStore.add(name, content)
      sendJson(res, 201, meta)
    } catch (err) {
      const message = err instanceof Error ? err.message : 'Invalid upload'
      sendJson(res, 400, { message })
    }
    return
  }

  if (method === 'DELETE' && pathname.startsWith('/ai/docs/')) {
    const id = decodeURIComponent(pathname.slice('/ai/docs/'.length))
    const deleted = deps.docStore.delete(id)
    sendJson(res, deleted ? 200 : 404, { deleted })
    return
  }

  if (method === 'POST' && pathname === '/ai/chat') {
    const raw = await readJsonBody(req, MAX_REQUEST_BYTES)
    const parsed = parseChatRequestBody(raw)

    if (deps.registry.listPublicProviders().length === 0) {
      sendJson(res, 503, {
        message:
          'No LLM provider is configured on the AI assistant sidecar. Set OPENAI_API_KEY or ANTHROPIC_API_KEY.',
      })
      return
    }

    const sse = openSseStream(req, res)
    try {
      await runAgentChatTurn(
        {
          bearerToken: token,
          model: parsed.model,
          reasoning: parsed.reasoning,
          turns: parsed.turns,
          context: parsed.context,
          uiBridge: parsed.uiBridge,
        },
        deps,
        (ev) => sse.send(ev),
        sse.signal,
      )
    } finally {
      sse.close()
    }
    return
  }

  sendJson(res, 404, { message: `Unknown route ${method} ${pathname}` })
}
