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
      if (url.pathname === '/admissions') {
        res.writeHead(404, { 'Content-Type': 'application/json' })
        res.end(JSON.stringify({ reason: 'undeclared', message: 'The host is not declared' }))
        return
      }
      res.writeHead(404)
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
              model: 'claude-sonnet-5-6',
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
            model: 'claude-sonnet-5-6',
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
    const dc = createDcClient(config.dcUpstreamUrl)
    registry = createProviderRegistry(config, observer, dc)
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
    expect(json['defaultModel']).toBe('claude-sonnet-5-6')
    expect(json['uiBridge']).toBe(true)
    expect(json['skills']).toEqual(['composing', 'operate', 'run', 'specify', 'start'])
  })

  it('runs a real AnthropicProvider SSE tool loop with prompt_caching, dc validation, proposal card, and observer usage', async () => {
    const resp = await fetch(`${assistantBaseUrl}/ai/chat`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${DC_TOKEN}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({
        model: 'claude-sonnet-5-6',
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

    // Confirm real @descoped/llm-client wire payload sent top-level cache_control + x-api-key + embedded DCL specify skill
    expect(anthropicRequests).toHaveLength(2)
    expect(anthropicRequests[0]!.headers['x-api-key']).toBe(FAKE_ANTHROPIC_KEY)
    expect(anthropicRequests[0]!.body['cache_control']).toEqual({ type: 'ephemeral' })
    expect(String(anthropicRequests[0]!.body['system'])).toContain('Loaded skill: specify (dcl)')
    expect(String(anthropicRequests[0]!.body['system'])).toContain('Write a specification for dc')

    // Confirm LlmObserver logged CallEndEvent.usage with zero secret values
    const callEndLogs = observerLogs.filter((l) => l['event'] === 'llm_call_end')
    expect(callEndLogs).toHaveLength(2)
    expect((callEndLogs[0]!['usage'] as Record<string, unknown>)['cached_tokens']).toBe(800)
    expect(JSON.stringify(observerLogs)).not.toContain(FAKE_ANTHROPIC_KEY)
  })

  it('executes bidirectional ui_tool_call over SSE and resumes the LLM turn after POST /ai/tool-result', async () => {
    // Dedicated mock Anthropic server that invokes ui_load_example on round 1 and summarizes on round 2
    let uiRound = 0
    const uiAnthropicServer = http.createServer((req, res) => {
      const chunks: Buffer[] = []
      req.on('data', (c: Buffer) => chunks.push(c))
      req.on('end', () => {
        uiRound += 1
        res.writeHead(200, { 'Content-Type': 'text/event-stream; charset=utf-8' })
        const writeEv = (ev: string, data: unknown) => {
          res.write(`event: ${ev}\ndata: ${JSON.stringify(data)}\n\n`)
        }
        if (uiRound === 1) {
          writeEv('message_start', {
            type: 'message_start',
            message: { id: 'msg_ui_1', model: 'claude-sonnet-5-6', usage: { input_tokens: 500, output_tokens: 0 } },
          })
          writeEv('content_block_start', { index: 0, content_block: { type: 'text', text: '' } })
          writeEv('content_block_delta', { index: 0, delta: { type: 'text_delta', text: 'Loading the example.' } })
          writeEv('content_block_stop', { index: 0 })
          writeEv('content_block_start', {
            index: 1,
            content_block: { type: 'tool_use', id: 'toolu_ui_1', name: 'ui_load_example', input: {} },
          })
          writeEv('content_block_delta', {
            index: 1,
            delta: { type: 'input_json_delta', partial_json: JSON.stringify({ name: 'acme-orders' }) },
          })
          writeEv('content_block_stop', { index: 1 })
          writeEv('message_delta', { delta: { stop_reason: 'tool_use' }, usage: { output_tokens: 25 } })
          writeEv('message_stop', { type: 'message_stop' })
          res.end()
          return
        }
        writeEv('message_start', {
          type: 'message_start',
          message: { id: 'msg_ui_2', model: 'claude-sonnet-5-6', usage: { input_tokens: 600, output_tokens: 0 } },
        })
        writeEv('content_block_start', { index: 0, content_block: { type: 'text', text: '' } })
        writeEv('content_block_delta', {
          index: 0,
          delta: { type: 'text_delta', text: 'Loaded acme-orders.dc directly into your Editor.' },
        })
        writeEv('content_block_stop', { index: 0 })
        writeEv('message_delta', { delta: { stop_reason: 'end_turn' }, usage: { output_tokens: 15 } })
        writeEv('message_stop', { type: 'message_stop' })
        res.end()
      })
    })
    await new Promise<void>((resolve) => uiAnthropicServer.listen(0, '127.0.0.1', resolve))
    const uiAnthropicPort = (uiAnthropicServer.address() as AddressInfo).port
    const dcPort = (mockDcServer.address() as AddressInfo).port

    const cfg = loadEnvConfig({
      DC_UPSTREAM_URL: `http://127.0.0.1:${dcPort}`,
      ANTHROPIC_API_KEY: FAKE_ANTHROPIC_KEY,
      ANTHROPIC_BASE_URL: `http://127.0.0.1:${uiAnthropicPort}`,
    })
    const dc = createDcClient(cfg.dcUpstreamUrl)
    const reg = createProviderRegistry(cfg, createStructuredObserver(() => {}), dc)
    const srv = createAssistantHttpServer({
      registry: reg,
      dc,
      kb: loadKnowledgeBase(),
      languageCache: new LiveLanguageCache(dc),
      docStore: new EphemeralDocStore(),
      maxToolRounds: 4,
      maxOutputTokens: 1024,
    })
    await new Promise<void>((resolve) => srv.listen(0, '127.0.0.1', resolve))
    const baseUrl = `http://127.0.0.1:${(srv.address() as AddressInfo).port}`

    try {
      const resp = await fetch(`${baseUrl}/ai/chat`, {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${DC_TOKEN}`,
          'Content-Type': 'application/json',
        },
        body: JSON.stringify({
          model: 'claude-sonnet-5-6',
          uiBridge: true,
          turns: [{ role: 'user', text: 'Load acme-orders into the editor.' }],
        }),
      })
      expect(resp.status).toBe(200)
      const reader = resp.body!.getReader()
      const decoder = new TextDecoder()
      let buffer = ''
      const seen: Array<{ event: string; data: Record<string, unknown> }> = []

      while (true) {
        const { value, done } = await reader.read()
        if (done) break
        buffer += decoder.decode(value, { stream: true })
        let idx = buffer.indexOf('\n\n')
        while (idx !== -1) {
          const frame = buffer.slice(0, idx)
          buffer = buffer.slice(idx + 2)
          const lines = frame.split('\n')
          const event = lines.find((l) => l.startsWith('event: '))?.slice(7) ?? ''
          const dataLine = lines.find((l) => l.startsWith('data: '))?.slice(6) ?? '{}'
          if (event) {
            const data = JSON.parse(dataLine) as Record<string, unknown>
            seen.push({ event, data })
            if (event === 'ui_tool_call') {
              const postRes = await fetch(`${baseUrl}/ai/tool-result`, {
                method: 'POST',
                headers: {
                  Authorization: `Bearer ${DC_TOKEN}`,
                  'Content-Type': 'application/json',
                },
                body: JSON.stringify({
                  callId: data['callId'],
                  requestId: data['requestId'],
                  ok: true,
                  summary: 'Loaded acme-orders.dc into Editor',
                  data: { file: 'acme-orders.dc', specificationId: 'AcmeOrders' },
                }),
              })
              expect(postRes.status).toBe(200)
            }
          }
          idx = buffer.indexOf('\n\n')
        }
      }

      expect(seen.some((e) => e.event === 'ui_tool_call' && e.data['name'] === 'ui_load_example')).toBe(true)
      expect(
        seen.some((e) => e.event === 'tool_end' && e.data['summary'] === 'Loaded acme-orders.dc into Editor'),
      ).toBe(true)
      expect(
        seen.some((e) => e.event === 'text_delta' && String(e.data['text']).includes('Loaded acme-orders.dc')),
      ).toBe(true)
      // the text of each round is a paragraph of its own
      expect(seen.filter((e) => e.event === 'text_delta').map((e) => e.data['text']).join('')).toBe(
        'Loading the example.\n\nLoaded acme-orders.dc directly into your Editor.',
      )
      expect(seen[seen.length - 1]?.event).toBe('done')
    } finally {
      reg.closeAll()
      await Promise.all([
        new Promise<void>((r) => srv.close(() => r())),
        new Promise<void>((r) => uiAnthropicServer.close(() => r())),
      ])
    }
  })

  it('runs no tool call of an answer the provider calls malformed, and counts no token the provider did not report', async () => {
    // one answer: a tool call, ended by Anthropic's stop reason for output that broke its schema, with no usage at all
    let asked = 0
    const anthropic = http.createServer((req, res) => {
      req.resume()
      req.on('end', () => {
        asked += 1
        res.writeHead(200, { 'Content-Type': 'text/event-stream; charset=utf-8' })
        const writeEv = (ev: string, data: unknown) => {
          res.write(`event: ${ev}\ndata: ${JSON.stringify(data)}\n\n`)
        }
        writeEv('message_start', { type: 'message_start', message: { id: 'msg_bad_1', model: 'claude-sonnet-5-6' } })
        writeEv('content_block_start', {
          index: 0,
          content_block: { type: 'tool_use', id: 'toolu_bad_1', name: 'ui_load_example', input: {} },
        })
        writeEv('content_block_delta', {
          index: 0,
          delta: { type: 'input_json_delta', partial_json: JSON.stringify({ name: 'acme-orders' }) },
        })
        writeEv('content_block_stop', { index: 0 })
        writeEv('message_delta', { delta: { stop_reason: 'schema_enforcement_failed' } })
        writeEv('message_stop', { type: 'message_stop' })
        res.end()
      })
    })
    await new Promise<void>((resolve) => anthropic.listen(0, '127.0.0.1', resolve))
    const cfg = loadEnvConfig({
      DC_UPSTREAM_URL: `http://127.0.0.1:${(mockDcServer.address() as AddressInfo).port}`,
      ANTHROPIC_API_KEY: FAKE_ANTHROPIC_KEY,
      ANTHROPIC_BASE_URL: `http://127.0.0.1:${(anthropic.address() as AddressInfo).port}`,
    })
    const dc = createDcClient(cfg.dcUpstreamUrl)
    const reg = createProviderRegistry(cfg, createStructuredObserver(() => {}), dc)
    const srv = createAssistantHttpServer({
      registry: reg,
      dc,
      kb: loadKnowledgeBase(),
      languageCache: new LiveLanguageCache(dc),
      docStore: new EphemeralDocStore(),
      maxToolRounds: 4,
      maxOutputTokens: 1024,
    })
    await new Promise<void>((resolve) => srv.listen(0, '127.0.0.1', resolve))
    try {
      const resp = await fetch(`http://127.0.0.1:${(srv.address() as AddressInfo).port}/ai/chat`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${DC_TOKEN}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({
          model: 'claude-sonnet-5-6',
          uiBridge: true,
          turns: [{ role: 'user', text: 'Load acme-orders into the editor.' }],
        }),
      })
      expect(resp.status).toBe(200)
      const events = (await resp.text())
        .trim()
        .split('\n\n')
        .map((frame) => {
          const lines = frame.split('\n')
          const event = lines.find((l) => l.startsWith('event: '))?.slice(7) ?? ''
          const dataLine = lines.find((l) => l.startsWith('data: '))?.slice(6) ?? '{}'
          return { event, data: JSON.parse(dataLine) as Record<string, unknown> }
        })

      // the tool call was never handed to the UI, and the provider was not asked a second time
      expect(events.some((e) => e.event === 'ui_tool_call')).toBe(false)
      expect(events.some((e) => e.event === 'tool_end')).toBe(false)
      expect(asked).toBe(1)
      expect(events.find((e) => e.event === 'error')?.data).toMatchObject({ kind: 'malformed_output', retryable: true })
      expect(events.find((e) => e.event === 'usage')?.data).toEqual({
        inputTokens: null,
        outputTokens: null,
        cachedTokens: null,
        rounds: 1,
      })
      expect(events[events.length - 1]).toEqual({ event: 'done', data: { finishReason: 'malformed_output' } })
    } finally {
      reg.closeAll()
      await Promise.all([
        new Promise<void>((r) => srv.close(() => r())),
        new Promise<void>((r) => anthropic.close(() => r())),
      ])
    }
  })
})
