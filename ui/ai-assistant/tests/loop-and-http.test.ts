import http from 'node:http'
import type { AddressInfo } from 'node:net'
import { afterAll, beforeAll, describe, expect, it } from 'vitest'
import { createStructuredObserver } from '../src/agent/observer.js'
import { loadEnvConfig } from '../src/config/env.js'
import { createProviderRegistry, type ProviderRegistry } from '../src/config/providers.js'
import { createDcClient } from '../src/dc/client.js'
import { createAssistantHttpServer } from '../src/http/routes.js'
import { EphemeralDocStore } from '../src/knowledge/doc-inspector.js'
import { loadKnowledgeBase } from '../src/knowledge/index.js'
import { LiveLanguageCache } from '../src/knowledge/language-cache.js'

const DC_TOKEN = 'test-dc-bearer-token-with-at-least-32-characters'
const FAKE_ANTHROPIC_KEY = 'sk-ant-test-only-never-leak-this-secret'

interface ObservedRequest {
  readonly headers: http.IncomingHttpHeaders
  readonly body: Record<string, unknown>
}

describe('sidecar end-to-end loopback wire & tool loop', () => {
  let mockDcServer: http.Server
  let mockAnthropicServer: http.Server
  let assistantServer: http.Server
  let assistantBaseUrl: string
  let registry: ProviderRegistry
  const anthropicRequests: ObservedRequest[] = []
  const observerLogs: Record<string, unknown>[] = []

  beforeAll(async () => {
    // 1. Mock dc server enforcing Bearer auth and exposing /ping, /language, /specifications/validate, /health?config
    mockDcServer = http.createServer(async (req, res) => {
      if (req.headers['authorization'] !== `Bearer ${DC_TOKEN}`) {
        res.writeHead(401)
        res.end()
        return
      }
      const url = new URL(req.url ?? '/', 'http://localhost')
      if (url.pathname === '/ping') {
        res.writeHead(200)
        res.end()
        return
      }
      if (url.pathname === '/language') {
        res.writeHead(200, { 'Content-Type': 'application/json' })
        res.end(
          JSON.stringify({
            features: [
              { feature: 'api', version: '1', kind: 'domain', title: 'HTTP API', document: '/language/api/1' },
              { feature: 'jq', version: '1', kind: 'query-language', title: 'jq', document: '/language/jq/1' },
            ],
          }),
        )
        return
      }
      if (url.pathname.startsWith('/language/')) {
        res.writeHead(200, { 'Content-Type': 'application/json' })
        res.end(
          JSON.stringify({
            feature: 'api',
            version: '1',
            kind: 'domain',
            title: 'HTTP API',
            codes: [{ code: 'spec.not-in-uses', meaning: 'Add the feature to the uses line.' }],
          }),
        )
        return
      }
      if (url.pathname === '/specifications/validate' && req.method === 'POST') {
        res.writeHead(200, { 'Content-Type': 'application/json' })
        res.end(JSON.stringify({ valid: true, diagnostics: [] }))
        return
      }
      if (url.pathname === '/health') {
        res.writeHead(200, { 'Content-Type': 'application/json' })
        res.end(
          JSON.stringify({
            status: 'UP',
            configuration: { 'data.collector.credentials.acme-key.origins': '****' },
          }),
        )
        return
      }
      // Mirror dc SpecificationController empty 400 on unknown sub-paths
      res.writeHead(400)
      res.end()
    })

    await new Promise<void>((resolve) => mockDcServer.listen(0, '127.0.0.1', resolve))
    const dcPort = (mockDcServer.address() as AddressInfo).port

    // 2. Mock Anthropic Messages SSE server exercising the REAL @descoped/llm-client AnthropicProvider
    let round = 0
    mockAnthropicServer = http.createServer((req, res) => {
      const chunks: Buffer[] = []
      req.on('data', (c: Buffer) => chunks.push(c))
      req.on('end', () => {
        const body = JSON.parse(Buffer.concat(chunks).toString('utf8')) as Record<string, unknown>
        anthropicRequests.push({ headers: req.headers, body })
        round += 1

        res.writeHead(200, { 'Content-Type': 'text/event-stream; charset=utf-8' })

        const writeEvent = (ev: string, data: unknown) => {
          res.write(`event: ${ev}\ndata: ${JSON.stringify(data)}\n\n`)
        }

        if (round === 1) {
          // Round 1: thinking + propose_spec_edit tool call
          writeEvent('message_start', {
            type: 'message_start',
            message: {
              id: 'msg_1',
              model: 'claude-sonnet-4-6',
              usage: { input_tokens: 1200, output_tokens: 0, cache_read_input_tokens: 800 },
            },
          })
          writeEvent('content_block_start', { index: 0, content_block: { type: 'thinking', thinking: '' } })
          writeEvent('content_block_delta', { index: 0, delta: { type: 'thinking_delta', thinking: 'Checking spec rules.' } })
          writeEvent('content_block_delta', { index: 0, delta: { type: 'signature_delta', signature: 'sig_round1' } })
          writeEvent('content_block_stop', { index: 0 })

          const toolInput = JSON.stringify({
            specification: 'specification AcmeOrders "Collect orders" {\n  uses api 1, jq 1\n  topic "acme-orders"\n  source "https://api.example.com" {\n    header x-key = secret \'acme-key\'\n  }\n  feed orders "/orders" {\n    items jq \'.orders[]\' key jq \'.id\' { store order }\n  }\n}',
            title: 'AcmeOrders specification',
            summary: 'Collects Acme orders with secret header.',
            notes: ['Start with limit=10 on your first run.'],
          })
          writeEvent('content_block_start', {
            index: 1,
            content_block: { type: 'tool_use', id: 'toolu_1', name: 'propose_spec_edit', input: {} },
          })
          writeEvent('content_block_delta', {
            index: 1,
            delta: { type: 'input_json_delta', partial_json: toolInput },
          })
          writeEvent('content_block_stop', { index: 1 })
          writeEvent('message_delta', {
            delta: { stop_reason: 'tool_use' },
            usage: { output_tokens: 90 },
          })
          writeEvent('message_stop', { type: 'message_stop' })
          res.end()
          return
        }

        // Round 2: final prose answer after tool result
        writeEvent('message_start', {
          type: 'message_start',
          message: {
            id: 'msg_2',
            model: 'claude-sonnet-4-6',
            usage: { input_tokens: 1400, output_tokens: 0, cache_read_input_tokens: 1100 },
          },
        })
        writeEvent('content_block_start', { index: 0, content_block: { type: 'text', text: '' } })
        writeEvent('content_block_delta', {
          index: 0,
          delta: { type: 'text_delta', text: 'Your verified AcmeOrders specification is ready to apply.' },
        })
        writeEvent('content_block_stop', { index: 0 })
        writeEvent('message_delta', {
          delta: { stop_reason: 'end_turn' },
          usage: { output_tokens: 20 },
        })
        writeEvent('message_stop', { type: 'message_stop' })
        res.end()
      })
    })

    await new Promise<void>((resolve) => mockAnthropicServer.listen(0, '127.0.0.1', resolve))
    const anthropicPort = (mockAnthropicServer.address() as AddressInfo).port

    const config = loadEnvConfig({
      DC_UPSTREAM_URL: `http://127.0.0.1:${dcPort}`,
      ANTHROPIC_API_KEY: FAKE_ANTHROPIC_KEY,
      ANTHROPIC_BASE_URL: `http://127.0.0.1:${anthropicPort}`,
    })
    const observer = createStructuredObserver((line) => observerLogs.push(JSON.parse(line) as Record<string, unknown>))
    registry = createProviderRegistry(config, observer)
    const dc = createDcClient(config.dcUpstreamUrl)
    assistantServer = createAssistantHttpServer({
      registry,
      dc,
      kb: loadKnowledgeBase(),
      languageCache: new LiveLanguageCache(dc),
      docStore: new EphemeralDocStore(),
      maxToolRounds: 4,
      maxOutputTokens: 1024,
    })

    await new Promise<void>((resolve) => assistantServer.listen(0, '127.0.0.1', resolve))
    const assistantPort = (assistantServer.address() as AddressInfo).port
    assistantBaseUrl = `http://127.0.0.1:${assistantPort}`
  })

  afterAll(async () => {
    registry?.closeAll()
    await Promise.all([
      new Promise<void>((r) => assistantServer?.close(() => r())),
      new Promise<void>((r) => mockAnthropicServer?.close(() => r())),
      new Promise<void>((r) => mockDcServer?.close(() => r())),
    ])
  })

  it('refuses unauthenticated /ai/health and /ai/chat with 401 and exposes zero secrets when authenticated', async () => {
    const unauth = await fetch(`${assistantBaseUrl}/ai/health`)
    expect(unauth.status).toBe(401)

    const auth = await fetch(`${assistantBaseUrl}/ai/health`, {
      headers: { Authorization: `Bearer ${DC_TOKEN}` },
    })
    expect(auth.status).toBe(200)
    const text = await auth.text()
    expect(text).not.toContain(FAKE_ANTHROPIC_KEY)
    expect(text).not.toContain(DC_TOKEN)

    const json = JSON.parse(text) as Record<string, unknown>
    expect(json['status']).toBe('UP')
    expect(json['defaultModel']).toBe('claude-sonnet-4-6')
  })

  it('runs a real AnthropicProvider SSE tool loop with prompt_caching, dc validation, proposal card, and observer usage', async () => {
    const resp = await fetch(`${assistantBaseUrl}/ai/chat`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${DC_TOKEN}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({
        model: 'claude-sonnet-4-6',
        reasoning: 'low',
        turns: [{ role: 'user', text: 'Create an Acme orders spec with a secret header.' }],
      }),
    })
    expect(resp.status).toBe(200)
    const rawSse = await resp.text()

    // Never leaks API key or dc bearer token
    expect(rawSse).not.toContain(FAKE_ANTHROPIC_KEY)
    expect(rawSse).not.toContain(DC_TOKEN)

    // Parse SSE frames
    const events = rawSse
      .trim()
      .split('\n\n')
      .map((frame) => {
        const lines = frame.split('\n')
        const event = lines.find((l) => l.startsWith('event: '))?.slice(7) ?? ''
        const dataLine = lines.find((l) => l.startsWith('data: '))?.slice(6) ?? '{}'
        return { event, data: JSON.parse(dataLine) as Record<string, unknown> }
      })

    expect(events.some((e) => e.event === 'thinking_delta')).toBe(true)
    expect(events.some((e) => e.event === 'tool_start' && e.data['name'] === 'propose_spec_edit')).toBe(true)

    const proposal = events.find((e) => e.event === 'proposal')
    expect(proposal).toBeDefined()
    const payload = (proposal!.data['payload'] as Record<string, unknown>)
    expect(payload['valid']).toBe(true)
    const reqs = payload['operatorRequirements'] as Array<Record<string, unknown>>
    expect(reqs[0]?.['propertyKey']).toBe('data.collector.credentials.acme-key.origins')
    expect(reqs[0]?.['configured']).toBe(true)

    expect(events.some((e) => e.event === 'text_delta' && String(e.data['text']).includes('ready to apply'))).toBe(true)
    const usageEv = events.find((e) => e.event === 'usage')
    expect(usageEv?.data['cachedTokens']).toBe(1900)
    expect(events[events.length - 1]?.event).toBe('done')

    // Confirm real @descoped/llm-client wire payload sent top-level cache_control + x-api-key
    expect(anthropicRequests).toHaveLength(2)
    expect(anthropicRequests[0]!.headers['x-api-key']).toBe(FAKE_ANTHROPIC_KEY)
    expect(anthropicRequests[0]!.body['cache_control']).toEqual({ type: 'ephemeral' })

    // Confirm LlmObserver logged CallEndEvent.usage with zero secret values
    const callEndLogs = observerLogs.filter((l) => l['event'] === 'llm_call_end')
    expect(callEndLogs).toHaveLength(2)
    expect((callEndLogs[0]!['usage'] as Record<string, unknown>)['cached_tokens']).toBe(800)
    expect(JSON.stringify(observerLogs)).not.toContain(FAKE_ANTHROPIC_KEY)
  })
})
