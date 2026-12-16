import { describe, expect, it } from 'vitest'
import { compactTaggedHistory, normalizeHistoryForProvider, type TaggedMessage } from '../src/agent/history.js'
import { buildToolDefinitions } from '../src/agent/tools.js'
import { analyzeOperatorRequirements, extractConfigKeyNames } from '../src/dc/spec-analyzer.js'
import { EphemeralDocStore } from '../src/knowledge/doc-inspector.js'
import { loadKnowledgeBase } from '../src/knowledge/index.js'

describe('cross-provider history normalization', () => {
  it('strips foreign thinking blocks and vendor tool signatures when switching from OpenAI/Gemini to Anthropic', () => {
    const history: TaggedMessage[] = [
      { message: { role: 'user', content: [{ kind: 'text', text: 'Build a spec' }] } },
      {
        sourceProviderKind: 'openai',
        message: {
          role: 'assistant',
          content: [
            { kind: 'thinking', text: 'reasoning summary', encrypted: 'enc_openai_blob' },
            { kind: 'tool_use', id: 'call_1', name: 'validate_spec', input: { specification: 'x' }, signature: 'foreign_sig' },
          ],
        },
      },
      {
        message: {
          role: 'user',
          content: [{ kind: 'tool_result', tool_use_id: 'call_1', output: '{"valid":true}', is_error: false }],
        },
      },
    ]

    const normalized = normalizeHistoryForProvider(history, 'anthropic')
    expect(normalized).toHaveLength(3)
    const assistant = normalized[1]!
    expect(assistant.content).toEqual([
      { kind: 'tool_use', id: 'call_1', name: 'validate_spec', input: { specification: 'x' } },
    ])
  })

  it('preserves signed Anthropic thinking and redacted_thinking blocks when staying on Anthropic', () => {
    const history: TaggedMessage[] = [
      { message: { role: 'user', content: [{ kind: 'text', text: 'Hi' }] } },
      {
        sourceProviderKind: 'anthropic',
        message: {
          role: 'assistant',
          content: [
            { kind: 'thinking', text: 'step 1', signature: 'sig_abc123' },
            { kind: 'redacted_thinking', data: 'opaque_data' },
            { kind: 'text', text: 'Done' },
          ],
        },
      },
      { message: { role: 'user', content: [{ kind: 'text', text: 'Next' }] } },
    ]

    const normalized = normalizeHistoryForProvider(history, 'anthropic')
    expect(normalized[1]!.content).toHaveLength(3)
    expect(normalized[1]!.content[0]).toEqual({ kind: 'thinking', text: 'step 1', signature: 'sig_abc123' })
    expect(normalized[1]!.content[1]).toEqual({ kind: 'redacted_thinking', data: 'opaque_data' })
  })

  it('compacts history strictly on atomic exchange boundaries without orphaning tool_results', () => {
    const history: TaggedMessage[] = [
      { message: { role: 'user', content: [{ kind: 'text', text: 'A'.repeat(200) }] } },
      {
        sourceProviderKind: 'anthropic',
        message: {
          role: 'assistant',
          content: [{ kind: 'tool_use', id: 't1', name: 'validate_spec', input: { specification: 'B'.repeat(200) } }],
        },
      },
      {
        message: {
          role: 'user',
          content: [{ kind: 'tool_result', tool_use_id: 't1', output: 'C'.repeat(200), is_error: false }],
        },
      },
      { message: { role: 'user', content: [{ kind: 'text', text: 'Latest question' }] } },
    ]

    const compacted = compactTaggedHistory(history, 150)
    expect(compacted).toHaveLength(1)
    expect(compacted[0]!.message.content[0]).toEqual({ kind: 'text', text: 'Latest question' })
  })
})

describe('spec-analyzer & strict tool schemas', () => {
  it('extracts secrets, OAuth issuers, and settings and checks configured key names without reading values', () => {
    const spec = `specification Orders "Orders" {
  uses api 1, auth 1, jq 1
  topic "orders"
  auth partner oauth {
    issuer "https://login.partner.example/oauth"
    client id setting 'partner.client-id'
    client secret secret 'partner-secret'
  }
  source "https://api.partner.example/v1" {
    header x-api-key = secret 'partner-api-key'
  }
}`
    const configKeys = extractConfigKeyNames({
      configuration: {
        'data.collector.credentials.partner-secret.issuers': '****',
        'data.collector.settings.partner.client-id': '****',
      },
    })

    const reqs = analyzeOperatorRequirements(spec, configKeys)
    const byKey = new Map(reqs.map((r) => [r.propertyKey, r]))
    expect(byKey.get('data.collector.credentials.partner-secret.issuers')?.configured).toBe(true)
    expect(byKey.get('data.collector.credentials.partner-secret.origins')?.configured).toBe(false)
    expect(byKey.get('data.collector.credentials.partner-api-key.origins')?.suggestedValue).toBe('https://api.partner.example')
    expect(byKey.get('data.collector.settings.partner.client-id')?.configured).toBe(true)
  })

  it('builds strict-conformant schemas for all base and optional tools', () => {
    const baseTools = buildToolDefinitions({ draft: false, format: false, probe: false })
    const allTools = buildToolDefinitions({ draft: true, format: true, probe: true })
    expect(baseTools.length).toBeGreaterThanOrEqual(12)
    expect(allTools.length).toBe(baseTools.length + 3)
  })
})

describe('knowledge base & ephemeral doc inspector', () => {
  it('loads synced skills, docs, core grammars, and worked examples cleanly', () => {
    const kb = loadKnowledgeBase()
    expect(kb.bundle.coreGrammars['api']).toContain('feed')
    expect(kb.listExamples().some((e) => e.name === 'acme-orders')).toBe(true)
    const authToc = kb.readDoc('language/auth.md')
    expect(authToc.found).toBe(true)
    expect(authToc.headings?.some((h) => h.slug === 'grammar')).toBe(true)
  })

  it('detects OpenAPI and slices uploaded documents by query', () => {
    const store = new EphemeralDocStore()
    const meta = store.add(
      'orders-openapi.yaml',
      'openapi: 3.1.0\npaths:\n  /orders:\n    get:\n      summary: List orders\n',
    )
    expect(meta.kind).toBe('openapi')
    expect(meta.summary).toContain('/orders')
    const slice = store.inspect(meta.docId, { query: '/orders' })
    expect(slice['found']).toBe(true)
    expect(String(slice['excerpt'])).toContain('List orders')
  })
})
