import { describe, expect, it } from 'vitest'
import { ACME_GALLERY } from '@/generated/acme-gallery'
import { getDryRunRefusalReason, parseSpecification } from './spec-parser'

describe('spec-parser', () => {
  it('parses parameters, uses, topic, and feed from acme-slow', () => {
    const slow = ACME_GALLERY.find((entry) => entry.id === 'acme-slow')
    expect(slow).toBeDefined()
    const parsed = parseSpecification(slow!.text)

    expect(parsed.specificationId).toBe('AcmeOrdersFrom')
    expect(parsed.title).toBe('Acme orders, two pages a minute')
    expect(parsed.topic).toBe('acme-orders-from')
    expect(parsed.uses).toEqual([
      { feature: 'api', version: '1' },
      { feature: 'jq', version: '1' },
    ])
    expect(parsed.parameters).toEqual([
      { name: 'first', defaultValue: '1', kind: 'number', line: 4 },
    ])
    expect(parsed.hasCrawl).toBe(false)
    expect(parsed.functions).toHaveLength(1)
    expect(parsed.functions[0]?.id).toBe('orders')
    expect(parsed.functions[0]?.kind).toBe('feed')
  })

  it('detects crawl specifications for previous-topic support (FR-26)', () => {
    const recrawl = ACME_GALLERY.find((entry) => entry.id === 'acme-site-recrawl')
    expect(recrawl).toBeDefined()
    const parsed = parseSpecification(recrawl!.text)

    expect(parsed.hasCrawl).toBe(true)
    expect(parsed.parameters).toEqual([
      { name: 'run', defaultValue: '2', kind: 'string', line: 4 },
    ])
  })

  it('returns plain refusal reasons for journey, connector, process step, and request-start feeds (FR-12)', () => {
    const journeySpec = ACME_GALLERY.find((entry) => entry.id === 'acme-export-journey')!
    const parsedJourney = parseSpecification(journeySpec.text)
    expect(getDryRunRefusalReason(parsedJourney, 'export')).toBe('A dry run does not support a journey')
    expect(getDryRunRefusalReason(parsedJourney, 'orders')).toBeNull()

    const connectorParsed = parseSpecification(`
specification Sp "SP" {
  uses sharepoint 1
  topic "sp"
  sharepoint docs {
    site "https://example.com"
  }
}
`)
    expect(getDryRunRefusalReason(connectorParsed, 'docs')).toBe('A dry run does not support a connector')

    const processParsed = parseSpecification(`
specification Proc "Proc" {
  uses api 1
  topic "proc"
  source "https://api.example.com"
  get run "/items" {
    process custom
  }
}
`)
    expect(getDryRunRefusalReason(processParsed, 'run')).toBe('A dry run does not support a function with a process step')

    const reqStartFeed = parseSpecification(`
specification ReqStart "Feed" {
  uses api 1, jq 1
  topic "feed"
  source "https://api.example.com"
  feed items "/items?cursor=\${cursor}" {
    start cursor = request "/cursor"
    items jq '.[]' key jq '.id' {
      store item
    }
  }
}
`)
    expect(getDryRunRefusalReason(reqStartFeed, 'items', {})).toBe('Enter the paging value')
    expect(getDryRunRefusalReason(reqStartFeed, 'items', { cursor: 'abc' })).toBeNull()
  })
})
