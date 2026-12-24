import { describe, expect, it } from 'vitest'
import { jqOf, relativeTo, type JsonStep } from '@/components/shared'
import { firstFunction, GUIDES, startForm, storedNameOf, WAYS, writeText } from './ways'

describe('the text a guided start writes', () => {
  it('writes a feed paged by number, with a login header and a call for each entry', () => {
    const form = {
      ...startForm('pages'),
      source: 'https://api.example.com',
      id: 'AcmeOrders',
      title: 'The orders of the Acme API',
      topic: 'acme-orders',
      tokenSecret: 'acme.token',
      name: 'orders',
      path: '/orders',
      itemsQuery: '.orders[]',
      keyQuery: '.id',
      store: 'order',
      nextQuery: '.nextPage',
      detail: true,
      detailName: 'customer',
      detailPath: '/customers/${id}',
      detailArg: '.customer',
    }
    expect(writeText('pages', form)).toBe(
      [
        'specification AcmeOrders "The orders of the Acme API" {',
        '  uses api 1, jq 1',
        '  topic "acme-orders"',
        "  parameter token = secret 'acme.token'",
        '',
        '  source "https://api.example.com" {',
        '    header accept = "application/json"',
        '    header Authorization = "Bearer ${token}"',
        '  }',
        '',
        '  feed orders "/orders?page=${page}" {',
        '    start page = 1',
        "    items jq '.orders[]' key jq '.id' {",
        '      store order',
        "      call customer(id = jq '.customer')",
        '    }',
        "    next page = jq '.nextPage'",
        '  }',
        '',
        '  get customer(id) "/customers/${id}" {',
        '    store customer',
        '  }',
        '}',
        '',
      ].join('\n'),
    )
    expect(firstFunction('pages', form)).toBe('orders')
  })

  it('pages by a cursor or by a link, and adds one to a page the source echoes', () => {
    const base = { ...startForm('pages'), name: 'events', path: '/events?size=50' }
    const cursor = writeText('pages', { ...base, paging: 'cursor', cursorParam: 'after', nextQuery: '.paging.next' })
    expect(cursor).toContain('feed events "/events?size=50&after=${cursor}" {')
    expect(cursor).toContain('start cursor = ""')
    expect(cursor).toContain("next cursor = jq '.paging.next'")

    const link = writeText('pages', { ...base, source: 'https://api.example.com/', paging: 'link', nextQuery: '.links.next' })
    expect(link).toContain('feed events "${link}" {')
    expect(link).toContain('start link = "https://api.example.com/events?size=50"')

    const echoed = writeText('pages', { ...base, nextQuery: '.page', nextPlusOne: true })
    expect(echoed).toContain("next page = jq '.page' + 1")
  })

  it('writes one list, one streamed file and a crawl', () => {
    const list = writeText('list', { ...startForm('list'), name: 'reports', path: '/reports', itemsQuery: '.[]', keyQuery: '.name' })
    expect(list).toContain('get reports "/reports" {')
    expect(list).toContain("items jq '.[]' key jq '.name' {")

    const file = writeText('file', { ...startForm('file'), name: 'orders', path: '/exports/orders.json', keyQuery: '.id' })
    expect(file).toContain("items json-items key jq '.id' {")

    const site = writeText('site', { ...startForm('site'), source: 'https://www.example.com', id: 'AcmeSite', within: '/docs/' })
    expect(site).toContain('uses api 1, crawl 1\n')
    expect(site).toContain('crawl site "/" {\n    within "/docs/"\n    sitemaps from robots\n    follow links to depth 2\n    keep html\n  }')
    expect(firstFunction('site', {})).toBe('site')

    // a crawl needs a source of URLs: without sitemaps it follows links
    const linksOnly = writeText('site', { ...startForm('site'), sitemaps: false, follow: false })
    expect(linksOnly).toContain('follow links to depth 2')
    expect(linksOnly).not.toContain('sitemaps')
  })

  it('keeps a quote of a value from ending its literal, and a name a name', () => {
    const text = writeText('list', {
      ...startForm('list'),
      id: '9 orders!',
      title: 'Say "hello"',
      tokenSecret: "it's",
      name: 'my list',
      keyQuery: ".name + 'x'",
    })
    expect(text).toContain('specification _9-orders "Say \\"hello\\"" {')
    expect(text).toContain("parameter token = secret 'it''s'")
    expect(text).toContain('get my-list "/" {')
    expect(text).toContain("key jq '.name + ''x''' {")
  })

  it('has steps for every guided way, and none for the others', () => {
    for (const way of WAYS) {
      expect(Boolean(GUIDES[way.id]), way.id).toBe(way.guided)
    }
  })

  it('makes a name a specification can be stored under', () => {
    expect(storedNameOf('AcmeOrders', 'x')).toBe('acme-orders')
    expect(storedNameOf(null, 'My file.dc')).toBe('my-file.dc')
    expect(storedNameOf(null, '...')).toBe('specification')
    expect(storedNameOf('A'.repeat(200), 'x').length).toBeLessThanOrEqual(100)
  })
})

describe('the query of a place in a JSON answer', () => {
  it('writes a jq query from a path', () => {
    expect(jqOf([])).toBe('.')
    expect(jqOf([{ field: 'orders' }, { each: true }])).toBe('.orders[]')
    expect(jqOf([{ each: true }, { field: 'id' }])).toBe('.[].id')
    expect(jqOf([{ field: 'paging' }, { field: 'next' }])).toBe('.paging.next')
    expect(jqOf([{ field: 'odd name' }, { field: 'x' }])).toBe('.["odd name"].x')
    expect(jqOf([{ field: 'a' }, { field: '@odata.nextLink' }])).toBe('.a["@odata.nextLink"]')
  })

  it('reads a place within an entry from the entry', () => {
    const entries: JsonStep[] = [{ field: 'orders' }, { each: true }]
    expect(relativeTo([...entries, { field: 'id' }], entries)).toEqual([{ field: 'id' }])
    expect(relativeTo([{ field: 'total' }], entries)).toBeNull()
  })
})
