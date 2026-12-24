import http from 'node:http'
import type { AddressInfo } from 'node:net'
import { afterAll, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import { dispatchToolCall, type ToolRunContext } from '../src/agent/tools.js'
import { createDcClient, type DcClient } from '../src/dc/client.js'
import { TurnRecord } from '../src/agent/turn-record.js'
import { EphemeralDocStore } from '../src/knowledge/doc-inspector.js'

interface Sent {
  readonly method: string
  readonly path: string
  readonly query: [string, string][]
  readonly contentType: string | undefined
  readonly authorization: string | undefined
  readonly body: string
}

let server: http.Server
let dc: DcClient
let sent: Sent[] = []
let answer: { status: number; body: unknown } = { status: 200, body: {} }

beforeAll(async () => {
  server = http.createServer((req, res) => {
    const chunks: Buffer[] = []
    req.on('data', (c: Buffer) => chunks.push(c))
    req.on('end', () => {
      const url = new URL(req.url ?? '/', 'http://localhost')
      sent.push({
        method: req.method ?? '',
        path: url.pathname,
        query: [...url.searchParams],
        contentType: req.headers['content-type'],
        authorization: req.headers['authorization'],
        body: Buffer.concat(chunks).toString('utf8'),
      })
      res.writeHead(answer.status, { 'Content-Type': 'application/json' })
      res.end(JSON.stringify(answer.body))
    })
  })
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve))
  dc = createDcClient(`http://127.0.0.1:${(server.address() as AddressInfo).port}`)
})

afterAll(async () => {
  await new Promise<void>((resolve) => server.close(() => resolve()))
})

beforeEach(() => {
  sent = []
})

const reply = (body: unknown, status = 200) => {
  answer = { status, body }
}

describe('dc client: format and draft', () => {
  it('posts the text to format and returns the text and diagnostics', async () => {
    reply({ text: null, diagnostics: [{ code: 'syntax.x' }] })
    await expect(dc.formatSpec('tok', 'specification F')).resolves.toEqual({
      text: null,
      diagnostics: [{ code: 'syntax.x' }],
    })
    expect(sent).toEqual([
      {
        method: 'POST',
        path: '/specifications/format',
        query: [],
        contentType: 'text/plain; charset=utf-8',
        authorization: 'Bearer tok',
        body: 'specification F',
      },
    ])
  })

  it('posts the document itself to draft, one query parameter for each resource', async () => {
    reply({ reader: 'openapi', text: 't', warnings: [], diagnostics: [] })
    const res = await dc.draftSpec('tok', {
      document: 'openapi: 3.1.0\n',
      reader: 'openapi',
      service: 'https://api.example.com',
      resources: ['/a', '/b'],
      id: 'A',
      topic: 'a',
    })
    expect(res).toEqual({ reader: 'openapi', text: 't', warnings: [], diagnostics: [] })
    expect(sent[0]).toMatchObject({
      method: 'POST',
      path: '/specifications/draft',
      query: [
        ['reader', 'openapi'],
        ['service', 'https://api.example.com'],
        ['resource', '/a'],
        ['resource', '/b'],
        ['id', 'A'],
        ['topic', 'a'],
      ],
      contentType: 'application/octet-stream',
      body: 'openapi: 3.1.0\n',
    })
  })

  it('sends no query parameter to list the resources, and throws the message of a refusal', async () => {
    reply({ message: 'No API document reader recognizes the document' }, 400)
    await expect(dc.draftSpec('tok', { document: 'x', resources: [] })).rejects.toMatchObject({
      status: 400,
      message: 'No API document reader recognizes the document',
    })
    expect(sent[0]?.query).toEqual([])
  })
})

describe('tool results of format, draft and a proposed fetch', () => {
  const docStore = new EphemeralDocStore()
  const proposals: unknown[] = []
  const turn = new TurnRecord()
  const run = (name: string, input: Record<string, string | string[] | null>) =>
    dispatchToolCall(name, input, {
      bearerToken: 'tok',
      dc,
      docStore,
      turn,
      onProposal: (proposal: unknown) => proposals.push(proposal),
    } as unknown as ToolRunContext)

  it('says whether the text was formatted', async () => {
    reply({ text: 'formatted', diagnostics: [] })
    await expect(run('format_spec', { specification: 's' })).resolves.toMatchObject({
      ok: true,
      summary: 'Formatted specification',
    })
    reply({ text: null, diagnostics: [{}] })
    await expect(run('format_spec', { specification: 's' })).resolves.toMatchObject({
      ok: false,
      summary: 'Not formatted: the text does not read (1 diagnostic)',
    })
  })

  it('lists the resources when resource is null, and drafts the ones named', async () => {
    const { docId } = docStore.add('api.yaml', 'openapi: 3.1.0\n')
    const input = { doc_id: docId, resource: null, reader: null, service: null, id: null, topic: null }
    reply({ reader: 'openapi', resources: ['/a', '/b'] })
    const listed = await run('draft_from_api_doc', input)
    expect(listed).toMatchObject({ ok: true, summary: 'Listed 2 resources of api.yaml' })
    expect(listed.output).toContain('<untrusted_source_data kind="draft_result">')

    reply({ reader: 'openapi', text: 't', warnings: [{}], diagnostics: [{ severity: 'ERROR' }] })
    await expect(run('draft_from_api_doc', { ...input, resource: ['/a'] })).resolves.toMatchObject({
      ok: true,
      summary: 'Drafted from api.yaml (1 warning, 1 error)',
    })
    expect(sent[1]?.query).toEqual([['resource', '/a']])
  })

  it('proposes a fetch of one answer to the operator, and sends nothing itself', async () => {
    const res = await run('propose_fetch_sample', {
      function_name: 'list',
      arguments_json: '{"page": 2}',
      reason: 'To see the entries of a page.',
    })
    expect(res).toMatchObject({ ok: true })
    expect(JSON.parse(res.output)).toMatchObject({ proposed: true, awaitingOperatorConfirmation: true })
    expect(proposals).toEqual([
      {
        kind: 'action',
        payload: {
          action: 'confirm_fetch_sample',
          label: 'Fetch one response of list',
          reason: 'To see the entries of a page.',
          target: 'list',
          arguments: { page: 2 },
        },
      },
    ])
    expect(sent).toEqual([])
  })

  it('dry runs a sample by its id, and refuses an id it does not have', async () => {
    const { docId } = docStore.add('200 from /orders', '{"data":[{"id":1}]}')
    const input = { specification: 'spec', function_name: 'list', doc_id: docId, body: null }
    reply({ items: [{}], next: 'c2' })
    await expect(run('dry_run_spec', input)).resolves.toMatchObject({ ok: true })
    expect(JSON.parse(sent[0]?.body ?? '')).toMatchObject({ response: { status: 200, body: '{"data":[{"id":1}]}' } })
    expect(turn.triedOf('spec')).toEqual([{ functionName: 'list', items: 1, next: '"c2"', problem: null }])

    await expect(run('dry_run_spec', { ...input, doc_id: 'gone' })).resolves.toMatchObject({ ok: false })
    expect(sent).toHaveLength(1)
  })

  it('keeps why dc does not try a function, and nothing of a text with errors', async () => {
    reply({ message: 'A journey has no dry run' }, 400)
    await run('dry_run_spec', { specification: 'journey', function_name: 'login', body: '' })
    expect(turn.triedOf('journey')).toMatchObject([{ functionName: 'login', items: null }])
    reply({ diagnostics: [{ severity: 'ERROR', code: 'spec.x', message: 'x' }] }, 400)
    await run('dry_run_spec', { specification: 'broken', function_name: 'login', body: '' })
    expect(turn.triedOf('broken')).toEqual([])
  })
})
