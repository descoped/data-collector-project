#!/usr/bin/env node
/**
 * Build-time knowledge bundler for dc-ai-assistant.
 *
 * Reads single sources of truth directly from the repository (never committing duplicate copies):
 * - claude-plugin/dc/skills/{specify,run,operate}/SKILL.md + specify/references/composing.md
 * - docs/language/*.md, docs/extensions/*.md, docs/user/*.md (indexed by ## H2 sections)
 * - examples/compose/acme/*.dc, examples/compose/crawl/crawl.dc, examples/compose/journey/journey.dc
 *
 * Security guard: aborts build if the Acme client secret ever appears in generated output.
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const ASSISTANT_DIR = path.resolve(__dirname, '..')
const REPO_ROOT = path.resolve(ASSISTANT_DIR, '..', '..')
const OUT_DIR = path.join(ASSISTANT_DIR, 'src', 'generated')
const OUT_FILE = path.join(OUT_DIR, 'knowledge.json')

function readIfExists(relPath) {
  const abs = path.join(REPO_ROOT, relPath)
  if (!fs.existsSync(abs)) return null
  return fs.readFileSync(abs, 'utf8')
}

function stripFrontMatter(md) {
  if (!md.startsWith('---\n')) return md
  const end = md.indexOf('\n---\n', 4)
  return end >= 0 ? md.slice(end + 5) : md
}

function slugifyHeading(text) {
  return text
    .replace(/\[([^\]]*)\]\([^)]*\)/g, '$1')
    .replace(/[`*]/g, '')
    .trim()
    .toLowerCase()
    .replace(/[^\w\- ]+/g, '')
    .replace(/\s+/g, '-')
}

function indexSections(md) {
  const clean = stripFrontMatter(md)
  const lines = clean.split('\n')
  let title = ''
  const sections = []
  let current = null
  let inFence = false

  for (const line of lines) {
    if (line.trim().startsWith('```')) {
      inFence = !inFence
    }
    if (!inFence && !title && line.startsWith('# ')) {
      title = line.slice(2).trim()
      continue
    }
    if (!inFence && line.startsWith('## ')) {
      if (current) {
        current.content = current.lines.join('\n').trim()
        current.bytes = Buffer.byteLength(current.content, 'utf8')
        delete current.lines
        sections.push(current)
      }
      const heading = line.slice(3).trim()
      current = {
        heading,
        slug: slugifyHeading(heading),
        lines: [line],
      }
      continue
    }
    if (current) {
      current.lines.push(line)
    }
  }

  if (current) {
    current.content = current.lines.join('\n').trim()
    current.bytes = Buffer.byteLength(current.content, 'utf8')
    delete current.lines
    sections.push(current)
  }

  return { title, sections }
}

function listMarkdownFiles(relDir) {
  const abs = path.join(REPO_ROOT, relDir)
  if (!fs.existsSync(abs)) return []
  return fs
    .readdirSync(abs)
    .filter((f) => f.endsWith('.md'))
    .sort()
    .map((f) => `${relDir}/${f}`)
}

function loadSkills() {
  const map = {
    specify: 'claude-plugin/dc/skills/specify/SKILL.md',
    composing: 'claude-plugin/dc/skills/specify/references/composing.md',
    run: 'claude-plugin/dc/skills/run/SKILL.md',
    operate: 'claude-plugin/dc/skills/operate/SKILL.md',
    start: 'claude-plugin/dc/skills/start/SKILL.md',
  }
  const skills = {}
  for (const [key, relPath] of Object.entries(map)) {
    const raw = readIfExists(relPath)
    if (raw) {
      skills[key] = stripFrontMatter(raw).trim()
    }
  }
  return skills
}

function loadDocs() {
  const relFiles = [
    'docs/glossary.md',
    ...listMarkdownFiles('docs/language'),
    ...listMarkdownFiles('docs/extensions'),
    ...listMarkdownFiles('docs/user'),
  ]
  const pluginDocs = [
    ['extensions/css.md', 'plugins/query-css/docs/css.md'],
    ['extensions/browser.md', 'plugins/fetcher-browser/docs/browser.md'],
    ['extensions/sharepoint.md', 'plugins/connector-sharepoint/docs/sharepoint.md'],
  ]

  const docs = {}
  for (const rel of relFiles) {
    const raw = readIfExists(rel)
    if (!raw) continue
    const id = rel.replace(/^docs\//, '')
    docs[id] = indexSections(raw)
  }
  for (const [id, rel] of pluginDocs) {
    if (docs[id]) continue
    const raw = readIfExists(rel)
    if (!raw) continue
    docs[id] = indexSections(raw)
  }
  return docs
}

function loadExamples() {
  const examples = []
  const acmeDir = path.join(REPO_ROOT, 'examples/compose/acme')
  if (fs.existsSync(acmeDir)) {
    for (const file of fs.readdirSync(acmeDir).sort()) {
      if (!file.endsWith('.dc')) continue
      const content = fs.readFileSync(path.join(acmeDir, file), 'utf8').trim()
      examples.push({
        name: file.replace(/\.dc$/, ''),
        filename: file,
        source: `examples/compose/acme/${file}`,
        content,
      })
    }
  }

  const extras = [
    ['browser-crawl', 'examples/compose/crawl/crawl.dc'],
    ['browser-journey', 'examples/compose/journey/journey.dc'],
  ]
  for (const [name, rel] of extras) {
    const content = readIfExists(rel)
    if (content) {
      examples.push({
        name,
        filename: path.basename(rel),
        source: rel,
        content: content.trim(),
      })
    }
  }
  return examples
}

function extractCoreGrammars(docs) {
  const pick = ['language/core.md', 'language/api.md', 'language/jq.md']
  const out = {}
  for (const docId of pick) {
    const doc = docs[docId]
    if (!doc) continue
    const grammar = doc.sections.find((s) => s.slug === 'grammar')
    if (grammar) {
      out[docId.replace(/^language\//, '').replace(/\.md$/, '')] = grammar.content
    }
  }
  return out
}

const skills = loadSkills()
const docs = loadDocs()
const examples = loadExamples()
const coreGrammars = extractCoreGrammars(docs)

const payload = JSON.stringify(
  {
    generatedAt: 'build',
    skills,
    coreGrammars,
    docs,
    examples,
  },
  null,
  2,
)

// Build-time secret leakage guard (mirrors ui/scripts/sync-assets.mjs)
const secretPath = path.join(REPO_ROOT, 'examples/compose/acme/acme-client-secret')
if (fs.existsSync(secretPath)) {
  const secretValue = fs.readFileSync(secretPath, 'utf8').trim()
  if (secretValue.length > 0 && payload.includes(secretValue)) {
    console.error('FATAL: acme-client-secret leaked into generated knowledge bundle!')
    process.exit(1)
  }
}

fs.mkdirSync(OUT_DIR, { recursive: true })
fs.writeFileSync(OUT_FILE, payload + '\n', 'utf8')
console.log(
  `Synced dc AI knowledge: ${Object.keys(skills).length} skills, ${Object.keys(docs).length} docs, ${examples.length} examples (${Buffer.byteLength(payload, 'utf8')} bytes)`,
)
