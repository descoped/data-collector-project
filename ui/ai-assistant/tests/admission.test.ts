import http from 'node:http'
import type { AddressInfo } from 'node:net'
import { createRequest, userMessage, type LlmClientError } from '@descoped/llm-client'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { classifyClientError } from '../src/agent/loop.js'
import { createStructuredObserver } from '../src/agent/observer.js'
import { loadEnvConfig } from '../src/config/env.js'
import { createProviderRegistry, type ProviderRegistry } from '../src/config/providers.js'
import { asOperator, createDcLimiter } from '../src/dc/admission.js'
import { createDcClient } from '../src/dc/client.js'

const TOKEN = 'the-operators-token'

interface Asked {
  readonly method: string
  readonly path: string
  readonly authorization: string | undefined
  readonly body: Record<string, unknown> | null
}

type Reply = { readonly status: number; readonly body?: unknown }

async function serve(answer: (asked: Asked, res: http.ServerResponse) => void): Promise<{ server: http.Server; url: string }> {
  const server = http.createServer((req, res) => {
    const chunks: Buffer[] = []
    req.on('data', (chunk: Buffer) => chunks.push(chunk))
    req.on('end', () => {
      const text = Buffer.concat(chunks).toString('utf8')
      answer(
        {
          method: req.method ?? '',
          path: req.url ?? '',
          authorization: req.headers.authorization,
          body: text ? (JSON.parse(text) as Record<string, unknown>) : null,
        },
        res,
      )
    })
  })
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve))
  return { server, url: `http://127.0.0.1:${(server.address() as AddressInfo).port}` }
}

describe('calls to a vendor are admitted by the host limiter of dc', () => {
  let dcServer: http.Server
  let vendorServer: http.Server
  let vendorUrl: string
  let registry: ProviderRegistry
  let asked: Asked[]
  let vendorCalls: number
  let admission: (asked: Asked) => Reply | Promise<Reply>
  let vendor: (res: http.ServerResponse) => void
  let dcUrl: string

  const admitted: Reply = { status: 201, body: { id: 'a-1', readsBody: true, expiresInMillis: 900_000 } }

  beforeEach(async () => {
    asked = []
    vendorCalls = 0
    admission = () => admitted
    vendor = (res) => {
      res.writeHead(200, {
        'Content-Type': 'text/event-stream',
        'anthropic-ratelimit-tokens-remaining': '7',
        'x-internal': 'not for dc',
      })
      const events = [
        { type: 'message_start', message: { id: 'm', model: 'claude-sonnet-4-6', usage: { input_tokens: 1200, output_tokens: 0 } } },
        { type: 'content_block_start', index: 0, content_block: { type: 'text', text: '' } },
        { type: 'content_block_delta', index: 0, delta: { type: 'text_delta', text: 'the answer' } },
        { type: 'content_block_stop', index: 0 },
        { type: 'message_delta', delta: { stop_reason: 'end_turn' }, usage: { output_tokens: 34 } },
        { type: 'message_stop' },
      ]
      res.end(events.map((event) => `event: ${event.type}\ndata: ${JSON.stringify(event)}\n\n`).join(''))
    }
    const dc = await serve((request, res) => {
      asked.push(request)
      void Promise.resolve(request.path === '/admissions' ? admission(request) : { status: 200, body: {} }).then((reply) => {
        res.writeHead(reply.status, { 'Content-Type': 'application/json' })
        res.end(JSON.stringify(reply.body ?? {}))
      })
    })
    dcServer = dc.server
    dcUrl = dc.url
    const vendorSide = await serve((_, res) => {
      vendorCalls += 1
      vendor(res)
    })
    vendorServer = vendorSide.server
    vendorUrl = vendorSide.url
    registry = createProviderRegistry(
      loadEnvConfig({ DC_UPSTREAM_URL: dcUrl, ANTHROPIC_API_KEY: 'sk-test', ANTHROPIC_BASE_URL: vendorUrl }),
      createStructuredObserver(() => {}),
      createDcClient(dcUrl),
    )
  })

  afterEach(async () => {
    registry.closeAll()
    for (const server of [dcServer, vendorServer]) {
      server.closeAllConnections()
      await new Promise<void>((resolve) => server.close(() => resolve()))
    }
  })

  function call(): Promise<void> {
    return asOperator(TOKEN, async () => {
      const { chat, model } = registry.resolve('claude-sonnet-4-6')
      const request = createRequest({ model, messages: [userMessage('a question')], max_tokens: 1024 })
      for await (const _ of await chat.dispatchStream(request)) {
        // read to its end
      }
    })
  }

  async function told(count: number): Promise<Asked[]> {
    await expect.poll(() => asked.length).toBe(count)
    return asked
  }

  it('asks with the token of the operator, and tells the status, the rate limit headers and the usage', async () => {
    await call()
    const [ask, answer] = await told(2)
    expect(ask).toEqual({
      method: 'POST',
      path: '/admissions',
      authorization: `Bearer ${TOKEN}`,
      body: { url: vendorUrl, method: 'POST', within: 'PT30S' },
    })
    expect(answer?.path).toBe('/admissions/a-1/answer')
    expect(answer?.authorization).toBe(`Bearer ${TOKEN}`)
    expect(answer?.body).toEqual({
      status: 200,
      headers: { 'anthropic-ratelimit-tokens-remaining': '7' },
      body: { usage: { input_tokens: 1200, output_tokens: 34 } },
    })
    expect(JSON.stringify(asked)).not.toMatch(/the answer|a question|sk-test/)
  })

  it('leaves the usage out when no cost line reads it', async () => {
    admission = () => ({ status: 201, body: { id: 'a-1', readsBody: false } })
    await call()
    expect((await told(2))[1]?.body).not.toHaveProperty('body')
  })

  it('sends a call to a host that is not declared, with nothing to tell', async () => {
    admission = () => ({ status: 404, body: { reason: 'undeclared', message: 'The host is not declared' } })
    await call()
    expect(vendorCalls).toBe(1)
    expect(asked).toHaveLength(1)
  })

  it('does not send a call that dc refuses, and says why', async () => {
    admission = () => ({ status: 409, body: { reason: 'blocked', message: 'The host vendor.example blocked dc' } })
    const refused = await call().catch((err: unknown) => err)
    expect(vendorCalls).toBe(0)
    expect(classifyClientError(refused)).toEqual({
      kind: 'limiter',
      message:
        'dc did not admit the call to the LLM provider: The host vendor.example blocked dc. See the Hosts page.',
      retryable: true,
    })
  })

  it('does not send a call that dc cannot be asked about', async () => {
    // 404 without the limiter's reason: a server without the endpoint, or a proxy with a wrong path
    for (const status of [401, 404, 500]) {
      admission = () => ({ status })
      await expect(call()).rejects.toMatchObject({ error: { kind: 'rate_limited', reason: 'limiter' } })
    }
    expect(vendorCalls).toBe(0)
  })

  it('has each attempt admitted, and tells dc of the 429 before the retry', async () => {
    const answers = vendor
    vendor = (res) => {
      if (vendorCalls > 1) return answers(res)
      res.writeHead(429, { 'Content-Type': 'application/json', 'Retry-After': '0' })
      res.end(JSON.stringify({ type: 'error', error: { type: 'rate_limit_error', message: 'slow down' } }))
    }
    await call()
    await told(4)
    expect(vendorCalls).toBe(2)
    const answersTold = asked.filter((request) => request.path.endsWith('/answer')).map((request) => request.body)
    expect(answersTold).toContainEqual({ status: 429, headers: { 'retry-after': '0' } })
  })

  it('tells dc of a refusal that the vendor sends within a 200 stream', async () => {
    vendor = (res) => {
      res.writeHead(200, { 'Content-Type': 'text/event-stream' })
      res.end('event: error\ndata: {"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}\n\n')
    }
    await expect(call()).rejects.toBeDefined()
    expect((await told(2))[1]?.body).toMatchObject({ status: 503 })
  })

  it('ends at once when it is cancelled while it waits, and gives a late permit back', async () => {
    let admit: (reply: Reply) => void = () => {}
    admission = () => new Promise<Reply>((resolve) => (admit = resolve))
    const limiter = createDcLimiter(createDcClient(dcUrl), new Map([['anthropic', vendorUrl]]))
    const cancel = new AbortController()
    const waiting = asOperator(TOKEN, () =>
      limiter.acquire({ operation: 'dispatch_stream', provider: 'anthropic', provider_kind: 'anthropic' }, cancel.signal),
    )
    const ended = waiting.catch((err: LlmClientError) => err.error.kind)
    await told(1)
    cancel.abort()
    expect(await ended).toBe('cancelled')
    admit(admitted)
    expect((await told(2))[1]).toMatchObject({ method: 'DELETE', path: '/admissions/a-1' })
  })
})
