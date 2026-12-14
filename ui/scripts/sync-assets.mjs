// Build-time asset sync for the dc operator UI.
// Reads Acme specs/answers from ../examples/compose/acme/ (EXPLICITLY excluding acme-client-secret)
// and TextMate grammars from ../docs/language/dc.tmLanguage.json and ../plugins/*/docs/*.tmLanguage.json,
// writing typed ESM modules to gitignored src/generated/.
import { existsSync, mkdirSync, readdirSync, readFileSync, writeFileSync } from 'node:fs'
import { basename, dirname, join, relative } from 'node:path'
import { fileURLToPath } from 'node:url'

const HERE = join(dirname(fileURLToPath(import.meta.url)), '..')
const ROOT = join(HERE, '..')
const ACME_DIR = join(ROOT, 'examples', 'compose', 'acme')
const OUT_DIR = join(HERE, 'src', 'generated')

const EXCLUDED_FILES = new Set(['acme-client-secret'])

const fail = (message) => {
  console.error(`sync-assets: ${message}`)
  process.exit(1)
}

const readJson = (file) => {
  try {
    return JSON.parse(readFileSync(file, 'utf8'))
  } catch (error) {
    return fail(`${relative(ROOT, file)} is not valid JSON: ${error.message}`)
  }
}

const SPEC_METADATA = {
  'acme-orders': {
    summary: 'Every order, page by page, each stored under its id.',
    mode: 'request functions',
    defaultFunction: 'orders',
    defaultArguments: { page: 1 },
    answers: [
      { path: 'api/orders/1.json', label: 'Orders page 1', contentType: 'application/json', status: 200 },
      { path: 'api/orders/2.json', label: 'Orders page 2', contentType: 'application/json', status: 200 },
      { path: 'api/orders/3.json', label: 'Orders page 3 (last)', contentType: 'application/json', status: 200 },
    ],
  },
  'acme-orders-customers': {
    summary: 'Every order with its customer stored beside it.',
    mode: 'request functions',
    defaultFunction: 'orders',
    defaultArguments: { page: 1 },
    answers: [
      { path: 'api/orders/1.json', label: 'Orders page 1', contentType: 'application/json', status: 200 },
      { path: 'api/customers/C-101.json', label: 'Customer C-101', contentType: 'application/json', status: 200 },
    ],
  },
  'acme-orders-page': {
    summary: 'First page of orders in a single request.',
    mode: 'request functions',
    defaultFunction: 'orders',
    defaultArguments: {},
    answers: [
      { path: 'api/orders/1.json', label: 'Orders page 1', contentType: 'application/json', status: 200 },
    ],
  },
  'acme-order-changes': {
    summary: 'Orders changed since the last run using a carried timestamp.',
    mode: 'request functions',
    defaultFunction: 'orders',
    defaultArguments: { page: 1 },
    answers: [
      { path: 'api/orders/1.json', label: 'Orders page 1', contentType: 'application/json', status: 200 },
    ],
  },
  'acme-site-crawl': {
    summary: 'Crawls www.example.com via sitemap and links to depth 2.',
    mode: 'crawl',
    defaultFunction: 'site',
    defaultArguments: {},
    answers: [
      { path: 'www/index.html', label: 'Home page (/)', contentType: 'text/html; charset=utf-8', status: 200 },
      { path: 'www/products.html', label: 'Products (/products)', contentType: 'text/html; charset=utf-8', status: 200 },
      { path: 'www/news/draft.html', label: 'Noindex page (/news/draft)', contentType: 'text/html; charset=utf-8', status: 200 },
    ],
  },
  'acme-site-recrawl': {
    summary: 'Crawls www.example.com into a per-run topic for comparison with an earlier crawl.',
    mode: 'crawl',
    defaultFunction: 'site',
    defaultArguments: {},
    answers: [
      { path: 'www/index.html', label: 'Home page (/)', contentType: 'text/html; charset=utf-8', status: 200 },
    ],
  },
  'acme-export-journey': {
    summary: 'Starts an export job, waits until done, and collects the exported orders file.',
    mode: 'journey',
    defaultFunction: 'orders',
    defaultArguments: { file: '/exports/E-1/orders.json' },
    answers: [
      { path: 'api/exports/orders.json', label: 'Exported orders file', contentType: 'application/json', status: 200 },
    ],
  },
  'acme-orders-oauth': {
    summary: 'Collects /v2/orders using an OAuth client credentials login.',
    mode: 'oauth',
    defaultFunction: 'orders',
    defaultArguments: { page: 1 },
    answers: [
      { path: 'api/orders/1.json', label: 'Orders page 1', contentType: 'application/json', status: 200 },
    ],
  },
  'acme-orders-limits': {
    summary: 'Collects orders and customers under concurrency caps, spacing, and budgets.',
    mode: 'limits',
    defaultFunction: 'orders',
    defaultArguments: { page: 1 },
    answers: [
      { path: 'api/orders/1.json', label: 'Orders page 1', contentType: 'application/json', status: 200 },
      { path: 'api/customers/C-101.json', label: 'Customer C-101', contentType: 'application/json', status: 200 },
    ],
  },
  'acme-reports': {
    summary: 'Collects daily reports and partners, triggering a 429 pause and a 451 block.',
    mode: 'limits',
    defaultFunction: 'reports',
    defaultArguments: {},
    answers: [
      { path: 'api/reports/daily.json', label: 'Daily reports', contentType: 'application/json', status: 200 },
    ],
  },
  'acme-slow': {
    summary: 'Collects orders at two pages a minute from parameter first — slow enough to watch and stop.',
    mode: 'limits',
    defaultFunction: 'orders',
    defaultArguments: { page: 1 },
    answers: [
      { path: 'api/orders/1.json', label: 'Orders page 1', contentType: 'application/json', status: 200 },
      { path: 'api/orders/2.json', label: 'Orders page 2', contentType: 'application/json', status: 200 },
    ],
  },
}

const parseSpecHeader = (text, fallbackId) => {
  const match = text.match(/^\s*specification\s+([A-Za-z_][A-Za-z0-9_-]*)\s+"([^"]*)"/m)
  return {
    specificationId: match ? match[1] : fallbackId,
    title: match ? match[2] : fallbackId,
  }
}

export function syncAssets() {
  if (!existsSync(ACME_DIR)) {
    fail(`Acme directory not found at ${ACME_DIR}`)
  }

  // Read secret value ONLY to assert it never leaks into any generated output.
  const secretPath = join(ACME_DIR, 'acme-client-secret')
  const forbiddenSecretValue = existsSync(secretPath) ? readFileSync(secretPath, 'utf8').trim() : null

  const dcFiles = readdirSync(ACME_DIR)
    .filter((name) => !EXCLUDED_FILES.has(name) && name.endsWith('.dc'))
    .sort()

  if (dcFiles.length === 0) {
    fail('No .dc files found in examples/compose/acme/')
  }

  const specs = dcFiles.map((file) => {
    const id = file.replace(/\.dc$/, '')
    const fullPath = join(ACME_DIR, file)
    const text = readFileSync(fullPath, 'utf8')
    const header = parseSpecHeader(text, id)
    const meta = SPEC_METADATA[id] || {
      summary: header.title,
      mode: 'request functions',
      defaultFunction: null,
      defaultArguments: {},
      answers: [],
    }
    const savedAnswers = meta.answers.map((answer) => {
      const answerPath = join(ACME_DIR, answer.path)
      if (!existsSync(answerPath)) {
        fail(`Missing saved answer ${answer.path} referenced by ${file}`)
      }
      return {
        id: `${id}:${answer.path}`,
        label: answer.label,
        path: answer.path,
        status: answer.status,
        contentType: answer.contentType,
        body: readFileSync(answerPath, 'utf8'),
      }
    })

    return {
      id,
      file,
      specificationId: header.specificationId,
      title: header.title,
      summary: meta.summary,
      mode: meta.mode,
      text,
      defaultFunction: meta.defaultFunction,
      defaultArguments: meta.defaultArguments,
      savedAnswers,
    }
  })

  const draftDocuments = [
    {
      id: 'acme-openapi',
      file: 'acme-openapi.yaml',
      label: 'Acme OpenAPI document (orders, v2 orders, customers)',
      contentType: 'application/yaml',
      text: readFileSync(join(ACME_DIR, 'acme-openapi.yaml'), 'utf8'),
    },
    {
      id: 'acme-metadata',
      file: 'acme-metadata.xml',
      label: 'Acme OData $metadata document (orders)',
      contentType: 'application/xml',
      text: readFileSync(join(ACME_DIR, 'acme-metadata.xml'), 'utf8'),
    },
  ]

  // Read and validate TextMate grammars (same checks as editors/vscode/scripts/build.mjs)
  const coreGrammarPath = join(ROOT, 'docs', 'language', 'dc.tmLanguage.json')
  if (!existsSync(coreGrammarPath)) {
    fail(`Core grammar not found at ${relative(ROOT, coreGrammarPath)}`)
  }
  const scopes = new Map()
  const takeGrammar = (file) => {
    const grammar = readJson(file)
    if (typeof grammar.scopeName !== 'string' || grammar.scopeName === '') {
      fail(`${relative(ROOT, file)} has no scopeName`)
    }
    if (scopes.has(grammar.scopeName)) {
      fail(`${relative(ROOT, file)} and ${relative(ROOT, scopes.get(grammar.scopeName))} share scopeName ${grammar.scopeName}`)
    }
    scopes.set(grammar.scopeName, file)
    return grammar
  }

  const dcGrammar = takeGrammar(coreGrammarPath)
  if (dcGrammar.scopeName !== 'source.dc') {
    fail('docs/language/dc.tmLanguage.json must have scopeName source.dc')
  }

  const pluginsDir = join(ROOT, 'plugins')
  const pluginGrammarFiles = readdirSync(pluginsDir, { withFileTypes: true })
    .filter((entry) => entry.isDirectory() && existsSync(join(pluginsDir, entry.name, 'docs')))
    .flatMap((entry) =>
      readdirSync(join(pluginsDir, entry.name, 'docs'))
        .filter((name) => name.endsWith('.tmLanguage.json'))
        .map((name) => join(pluginsDir, entry.name, 'docs', name)),
    )
    .sort()

  if (pluginGrammarFiles.length === 0) {
    fail('No plugin TextMate grammars found in plugins/*/docs/')
  }

  const pluginGrammars = pluginGrammarFiles.map((file) => {
    const grammar = takeGrammar(file)
    if (typeof grammar.injectionSelector !== 'string' || !grammar.injectionSelector.includes('source.dc')) {
      fail(`${relative(ROOT, file)} has no injectionSelector into source.dc`)
    }
    return {
      name: basename(file, '.tmLanguage.json'),
      scopeName: grammar.scopeName,
      grammar,
    }
  })

  const galleryOutput = `// Auto-generated by scripts/sync-assets.mjs — DO NOT EDIT OR COMMIT.
export interface AcmeSavedAnswer {
  id: string
  label: string
  path: string
  status: number
  contentType: string
  body: string
}

export interface AcmeGalleryEntry {
  id: string
  file: string
  specificationId: string
  title: string
  summary: string
  mode: string
  text: string
  defaultFunction: string | null
  defaultArguments: Record<string, string | number | boolean>
  savedAnswers: AcmeSavedAnswer[]
}

export interface AcmeDraftDocument {
  id: string
  file: string
  label: string
  contentType: string
  text: string
}

export const ACME_GALLERY: AcmeGalleryEntry[] = ${JSON.stringify(specs, null, 2)}

export const ACME_DRAFT_DOCUMENTS: AcmeDraftDocument[] = ${JSON.stringify(draftDocuments, null, 2)}
`

  const grammarsOutput = `// Auto-generated by scripts/sync-assets.mjs — DO NOT EDIT OR COMMIT.
export interface BundledPluginGrammar {
  name: string
  scopeName: string
  grammar: Record<string, unknown>
}

export const DC_GRAMMAR: Record<string, unknown> = ${JSON.stringify(dcGrammar, null, 2)}

export const PLUGIN_GRAMMARS: BundledPluginGrammar[] = ${JSON.stringify(pluginGrammars, null, 2)}
`

  if (forbiddenSecretValue && (galleryOutput.includes(forbiddenSecretValue) || grammarsOutput.includes(forbiddenSecretValue))) {
    fail('Security violation: acme-client-secret value detected in generated output')
  }

  mkdirSync(OUT_DIR, { recursive: true })
  writeFileSync(join(OUT_DIR, 'acme-gallery.ts'), galleryOutput, 'utf8')
  writeFileSync(join(OUT_DIR, 'grammars.ts'), grammarsOutput, 'utf8')

  return {
    specCount: specs.length,
    draftDocumentCount: draftDocuments.length,
    grammarCount: 1 + pluginGrammars.length,
  }
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const result = syncAssets()
  console.log(
    `sync-assets: generated ${result.specCount} Acme specs, ${result.draftDocumentCount} draft docs, ${result.grammarCount} grammars`,
  )
}
