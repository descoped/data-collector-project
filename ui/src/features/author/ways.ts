/**
 * The ways a source gives its data, and the text of a specification for each.
 *
 * A guided start is a form. Its text is written from the form alone (`writeText`), in the layout of dc's formatter,
 * and the server checks it like any other text: nothing here decides what is valid. Once the author changes the text
 * by hand, the text is the truth and the form is left.
 */

export type WayId = 'pages' | 'list' | 'file' | 'site' | 'job' | 'document'

export interface Way {
  id: WayId
  title: string
  /** When this is the way: one sentence in the words of someone who knows the source. */
  when: string
  /** The function it writes, and what becomes a position, as two short lines in the language's own words. */
  sketch: [string, string]
  /** Whether a form builds the text step by step, or the author starts from a text. */
  guided: boolean
}

export const WAYS: Way[] = [
  {
    id: 'pages',
    title: 'Pages of an API',
    when: 'The API gives its entries a page at a time: a page number, a cursor or a link to the next page.',
    sketch: ['feed  page 1 → page 2 → …', 'each entry of a page is a position'],
    guided: true,
  },
  {
    id: 'list',
    title: 'One answer with a list',
    when: 'One request answers with every entry, small enough to read whole.',
    sketch: ['get   one answer', 'each entry of its list is a position'],
    guided: true,
  },
  {
    id: 'file',
    title: 'One large file',
    when: 'An export or a bulk file: one JSON array of any size, read as a stream.',
    sketch: ['get   one document, streamed', 'each element is a position'],
    guided: true,
  },
  {
    id: 'site',
    title: 'A web site',
    when: 'Pages and documents of a site, found from its sitemaps and its links.',
    sketch: ['crawl sitemaps, links, scope', 'each page is a position'],
    guided: true,
  },
  {
    id: 'job',
    title: 'A job to wait for, or a login first',
    when: 'The source wants a request that starts an export, a wait until it is done, or a login in a browser.',
    sketch: ['journey post → wait → fetch', 'then the entries of what it gave'],
    guided: false,
  },
  {
    id: 'document',
    title: 'From an API document',
    when: 'You have the OpenAPI or OData document of the API. dc drafts the text and says what the document leaves open.',
    sketch: ['OpenAPI, OData $metadata', 'a draft with notes to review'],
    guided: false,
  },
]

export type Form = Record<string, string | number | boolean>

/** A step of a guided start: what it asks, and the fields of the form it fills. */
export interface GuideStep {
  id: string
  title: string
  /** What the author decides here, in one sentence. */
  ask: string
  fields: GuideField[]
  /** What to look at once the step is applied. */
  proof: 'text' | 'sample' | 'page'
}

export interface GuideField {
  name: string
  label: string
  help?: string
  kind: 'text' | 'query' | 'number' | 'choice' | 'switch'
  choices?: Array<{ value: string; label: string }>
  placeholder?: string
  /** A field a step is complete without. */
  optional?: boolean
  /** Shown only when another field has this value. */
  when?: { field: string; is: string | boolean }
  /** What the sample tree may fill this field with: a list, or a plain value of an item or of the page. */
  pick?: 'list' | 'item-value' | 'page-value'
}

const SOURCE_STEP: GuideStep = {
  id: 'source',
  title: 'The source',
  ask: 'Where the source is, what the collection is called, and how dc proves who it is.',
  proof: 'text',
  fields: [
    { name: 'source', label: 'Address of the source', kind: 'text', placeholder: 'https://api.example.com' },
    {
      name: 'id',
      label: 'Name of the specification',
      kind: 'text',
      help: 'A name of letters and digits. A task is known by it.',
      placeholder: 'AcmeOrders',
    },
    { name: 'title', label: 'What it collects, in a sentence', kind: 'text', placeholder: 'The orders of the Acme API' },
    {
      name: 'topic',
      label: 'Topic',
      kind: 'text',
      help: 'The stream the entries are published on.',
      placeholder: 'acme-orders',
    },
    {
      name: 'tokenSecret',
      label: 'Secret that holds a bearer token',
      kind: 'text',
      optional: true,
      help: 'The name of a secret, never its value. Leave empty for a source that asks for none. The operator binds the secret to the source.',
      placeholder: 'acme.token',
    },
  ],
}

const ITEMS_FIELDS: GuideField[] = [
  {
    name: 'itemsQuery',
    label: 'The entries of the answer',
    kind: 'query',
    help: 'A jq query that gives each entry. Choose the list in the sample.',
    placeholder: '.orders[]',
    pick: 'list',
  },
  {
    name: 'keyQuery',
    label: 'What tells one entry from another',
    kind: 'query',
    help: 'A jq query on one entry. Its value is the entry’s position in the stream: an id, or an id with a version.',
    placeholder: '.id',
    pick: 'item-value',
  },
  {
    name: 'store',
    label: 'Name of the stored entry',
    kind: 'text',
    placeholder: 'order',
  },
]

const DETAIL_STEP: GuideStep = {
  id: 'detail',
  title: 'More of each entry',
  ask: 'Whether each entry needs a request of its own, such as its customer or its lines.',
  proof: 'page',
  fields: [
    { name: 'detail', label: 'Fetch a document for each entry', kind: 'switch' },
    {
      name: 'detailName',
      label: 'Name of the document',
      kind: 'text',
      placeholder: 'customer',
      when: { field: 'detail', is: true },
    },
    {
      name: 'detailPath',
      label: 'Its address, with ${id} where the value goes',
      kind: 'text',
      placeholder: '/customers/${id}',
      when: { field: 'detail', is: true },
    },
    {
      name: 'detailArg',
      label: 'The value, read from the entry',
      kind: 'query',
      placeholder: '.customer',
      when: { field: 'detail', is: true },
      pick: 'item-value',
    },
  ],
}

export const GUIDES: Record<string, GuideStep[]> = {
  pages: [
    SOURCE_STEP,
    {
      id: 'request',
      title: 'The first page',
      ask: 'The address that lists the entries, and how the source tells one page from the next.',
      proof: 'sample',
      fields: [
        { name: 'name', label: 'Name of the list', kind: 'text', placeholder: 'orders' },
        { name: 'path', label: 'Address of the list', kind: 'text', placeholder: '/orders' },
        {
          name: 'paging',
          label: 'How the source pages',
          kind: 'choice',
          choices: [
            { value: 'page', label: 'A page number' },
            { value: 'cursor', label: 'A cursor from the answer' },
            { value: 'link', label: 'A link to the next page' },
          ],
        },
        {
          name: 'pageParam',
          label: 'Query parameter of the page or cursor',
          kind: 'text',
          placeholder: 'page',
          when: { field: 'paging', is: 'page' },
        },
        {
          name: 'cursorParam',
          label: 'Query parameter of the cursor',
          kind: 'text',
          placeholder: 'cursor',
          when: { field: 'paging', is: 'cursor' },
        },
        {
          name: 'startPage',
          label: 'Number of the first page',
          kind: 'number',
          when: { field: 'paging', is: 'page' },
        },
      ],
    },
    {
      id: 'items',
      title: 'The entries of a page',
      ask: 'Which part of the answer is the entries, and what makes each one its own.',
      proof: 'page',
      fields: ITEMS_FIELDS,
    },
    {
      id: 'next',
      title: 'The next page',
      ask: 'Where a page says what the next one is. The feed ends when this gives nothing.',
      proof: 'page',
      fields: [
        {
          name: 'nextQuery',
          label: 'The next page, read from the answer',
          kind: 'query',
          help: 'A jq query on the page. A page number the source does not give is the page it gave plus one.',
          placeholder: '.nextPage',
          pick: 'page-value',
        },
        {
          name: 'nextPlusOne',
          label: 'Add one to it',
          kind: 'switch',
          help: 'For a source that gives the page it answered, not the next.',
          when: { field: 'paging', is: 'page' },
        },
      ],
    },
    DETAIL_STEP,
  ],
  list: [
    SOURCE_STEP,
    {
      id: 'request',
      title: 'The request',
      ask: 'The address that answers with the list.',
      proof: 'sample',
      fields: [
        { name: 'name', label: 'Name of the list', kind: 'text', placeholder: 'reports' },
        { name: 'path', label: 'Address of the list', kind: 'text', placeholder: '/reports' },
      ],
    },
    {
      id: 'items',
      title: 'The entries',
      ask: 'Which part of the answer is the entries, and what makes each one its own.',
      proof: 'page',
      fields: ITEMS_FIELDS,
    },
    DETAIL_STEP,
  ],
  file: [
    SOURCE_STEP,
    {
      id: 'request',
      title: 'The file',
      ask: 'The address of the file. dc reads it as a stream, so its size does not matter.',
      proof: 'sample',
      fields: [
        { name: 'name', label: 'Name of the file’s entries', kind: 'text', placeholder: 'orders' },
        { name: 'path', label: 'Address of the file', kind: 'text', placeholder: '/exports/orders.json' },
      ],
    },
    {
      id: 'items',
      title: 'The entries',
      ask: 'Each element of the file’s array is an entry. Say what makes each one its own.',
      proof: 'page',
      fields: ITEMS_FIELDS.filter((field) => field.name !== 'itemsQuery'),
    },
  ],
  site: [
    {
      ...SOURCE_STEP,
      ask: 'The site, what the collection is called, and the topic its pages go to.',
      fields: SOURCE_STEP.fields.filter((field) => field.name !== 'tokenSecret'),
    },
    {
      id: 'scope',
      title: 'Where the crawl may go',
      ask: 'Where it starts and the part of the site it keeps to.',
      proof: 'text',
      fields: [
        { name: 'startPath', label: 'Where it starts', kind: 'text', placeholder: '/' },
        {
          name: 'within',
          label: 'The part of the site it keeps to',
          kind: 'text',
          help: 'A path. A URL outside it is never fetched.',
          placeholder: '/',
        },
      ],
    },
    {
      id: 'discovery',
      title: 'How it finds pages',
      ask: 'From the sitemaps the site publishes, from the links of its pages, or both.',
      proof: 'page',
      fields: [
        { name: 'sitemaps', label: 'The sitemaps that robots.txt lists', kind: 'switch' },
        { name: 'follow', label: 'The links of its pages', kind: 'switch' },
        {
          name: 'depth',
          label: 'How many links deep',
          kind: 'number',
          when: { field: 'follow', is: true },
        },
      ],
    },
  ],
}

export function startForm(way: WayId): Form {
  const common = { source: '', id: '', title: '', topic: '', tokenSecret: '' }
  switch (way) {
    case 'pages':
      return {
        ...common,
        name: '',
        path: '',
        paging: 'page',
        pageParam: 'page',
        cursorParam: 'cursor',
        startPage: 1,
        itemsQuery: '',
        keyQuery: '',
        store: '',
        nextQuery: '',
        nextPlusOne: false,
        detail: false,
        detailName: '',
        detailPath: '',
        detailArg: '',
      }
    case 'list':
      return {
        ...common,
        name: '',
        path: '',
        itemsQuery: '',
        keyQuery: '',
        store: '',
        detail: false,
        detailName: '',
        detailPath: '',
        detailArg: '',
      }
    case 'file':
      return { ...common, name: '', path: '', keyQuery: '', store: '' }
    case 'site':
      return { ...common, startPath: '/', within: '/', sitemaps: true, follow: true, depth: 2 }
    default:
      return common
  }
}

/** A text in double quotes: a backslash and a quote escaped. A `${name}` stays a placeholder. */
function quoted(text: string): string {
  return `"${text.replace(/\\/g, '\\\\').replace(/"/g, '\\"')}"`
}

/** A query as a raw literal: a quote in it is written twice. */
function jq(query: string): string {
  return `jq '${query.replace(/'/g, "''")}'`
}

function name(text: string, fallback: string): string {
  const cleaned = text.trim().replace(/[^A-Za-z0-9_-]+/g, '-').replace(/^-+|-+$/g, '')
  if (!cleaned) return fallback
  return /^[A-Za-z_]/.test(cleaned) ? cleaned : `_${cleaned}`
}

function str(form: Form, field: string, fallback = ''): string {
  const value = form[field]
  return value === undefined || value === '' ? fallback : String(value)
}

function joinQuery(path: string, parameter: string, placeholder: string): string {
  return `${path}${path.includes('?') ? '&' : '?'}${parameter}=\${${placeholder}}`
}

/**
 * The text of a specification for a way, from its form. A field not yet filled is written with a value that reads,
 * and the check says what is missing where it matters, so every step leaves a text the server can read.
 */
export function writeText(way: WayId, form: Form): string {
  const id = name(str(form, 'id'), 'Untitled')
  const title = str(form, 'title', 'A collection')
  const topic = str(form, 'topic', id.toLowerCase())
  const source = str(form, 'source', 'https://api.example.com')
  const tokenSecret = str(form, 'tokenSecret')
  const lines: string[] = []
  const usesJq = way !== 'site'

  lines.push(`specification ${id} ${quoted(title)} {`)
  lines.push(`  uses api 1${way === 'site' ? ', crawl 1' : ''}${usesJq ? ', jq 1' : ''}`)
  lines.push(`  topic ${quoted(topic)}`)
  if (tokenSecret && way !== 'site') {
    lines.push(`  parameter token = secret '${tokenSecret.replace(/'/g, "''")}'`)
  }
  lines.push('')

  if (way === 'site') {
    lines.push(`  source ${quoted(source)}`)
    lines.push('')
    lines.push(`  crawl site ${quoted(str(form, 'startPath', '/'))} {`)
    lines.push(`    within ${quoted(str(form, 'within', '/'))}`)
    if (form.sitemaps !== false) lines.push('    sitemaps from robots')
    if (form.follow !== false || form.sitemaps === false) {
      lines.push(`    follow links to depth ${Number(form.depth ?? 2) || 2}`)
    }
    lines.push('    keep html')
    lines.push('  }')
    lines.push('}')
    return `${lines.join('\n')}\n`
  }

  lines.push(`  source ${quoted(source)} {`)
  lines.push('    header accept = "application/json"')
  if (tokenSecret) lines.push('    header Authorization = "Bearer ${token}"')
  lines.push('  }')
  lines.push('')

  const fn = name(str(form, 'name'), 'entries')
  const path = str(form, 'path', '/')
  const store = name(str(form, 'store'), 'entry')
  const key = jq(str(form, 'keyQuery', '.id'))
  const detail = form.detail === true
  const detailName = name(str(form, 'detailName'), 'detail')
  const itemSteps = [`      store ${store}`]
  if (detail) itemSteps.push(`      call ${detailName}(id = ${jq(str(form, 'detailArg', '.id'))})`)

  if (way === 'pages') {
    const paging = str(form, 'paging', 'page')
    const variable = paging === 'page' ? 'page' : paging === 'cursor' ? 'cursor' : 'link'
    const url =
      paging === 'link'
        ? '${link}'
        : joinQuery(path, str(form, paging === 'page' ? 'pageParam' : 'cursorParam', variable), variable)
    lines.push(`  feed ${fn} ${quoted(url)} {`)
    if (paging === 'page') lines.push(`    start page = ${Number(form.startPage ?? 1) || 0}`)
    if (paging === 'cursor') lines.push('    start cursor = ""')
    if (paging === 'link') lines.push(`    start link = ${quoted(`${source.replace(/\/$/, '')}${path}`)}`)
    lines.push(`    items ${jq(str(form, 'itemsQuery', '.[]'))} key ${key} {`)
    lines.push(...itemSteps)
    lines.push('    }')
    const nextDefault = paging === 'page' ? '.nextPage' : paging === 'cursor' ? '.next' : '.nextLink'
    lines.push(
      `    next ${variable} = ${jq(str(form, 'nextQuery', nextDefault))}${
        paging === 'page' && form.nextPlusOne === true ? ' + 1' : ''
      }`,
    )
    lines.push('  }')
  } else {
    lines.push(`  get ${fn} ${quoted(path)} {`)
    const items = way === 'file' ? 'json-items' : jq(str(form, 'itemsQuery', '.[]'))
    lines.push(`    items ${items} key ${key} {`)
    lines.push(...itemSteps)
    lines.push('    }')
    lines.push('  }')
  }

  if (detail && way !== 'file') {
    lines.push('')
    lines.push(`  get ${detailName}(id) ${quoted(str(form, 'detailPath', `/${detailName}/\${id}`))} {`)
    lines.push(`    store ${detailName}`)
    lines.push('  }')
  }

  lines.push('}')
  return `${lines.join('\n')}\n`
}

/** The function a guided text sends first: the one to fetch a sample of and to try a page of. */
export function firstFunction(way: WayId, form: Form): string {
  return way === 'site' ? 'site' : name(str(form, 'name'), 'entries')
}

/** A name a specification can be stored under, from its id. */
export function storedNameOf(specificationId: string | null, fallback: string): string {
  const base = (specificationId ?? fallback)
    .trim()
    .replace(/([a-z0-9])([A-Z])/g, '$1-$2')
    .toLowerCase()
    .replace(/[^a-z0-9._-]+/g, '-')
    .replace(/^[^a-z0-9]+|[.-]+$/g, '')
  return base.slice(0, 100) || 'specification'
}
