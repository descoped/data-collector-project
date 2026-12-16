import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

export interface DocSection {
  readonly heading: string
  readonly slug: string
  readonly content: string
  readonly bytes: number
}

export interface IndexedDoc {
  readonly title: string
  readonly sections: readonly DocSection[]
}

export interface WorkedExample {
  readonly name: string
  readonly filename: string
  readonly source: string
  readonly content: string
}

export interface KnowledgeBundle {
  readonly skills: Record<string, string>
  readonly coreGrammars: Record<string, string>
  readonly docs: Record<string, IndexedDoc>
  readonly examples: readonly WorkedExample[]
}

export interface KnowledgeBase {
  readonly bundle: KnowledgeBundle
  listSkills(): readonly string[]
  getSkill(name: string): {
    readonly found: boolean
    readonly name?: string
    readonly content?: string
    readonly available?: readonly string[]
  }
  listDocIds(): readonly string[]
  readDoc(docId: string, heading?: string): {
    readonly found: boolean
    readonly title?: string
    readonly docId?: string
    readonly headings?: readonly { readonly heading: string; readonly slug: string; readonly bytes: number }[]
    readonly content?: string
    readonly message?: string
  }
  listExamples(): readonly { readonly name: string; readonly filename: string }[]
  getExample(name: string): WorkedExample | null
}

function defaultKnowledgePath(): string {
  const here = path.dirname(fileURLToPath(import.meta.url))
  const candidates = [
    path.resolve(here, '../generated/knowledge.json'),
    path.resolve(here, '../../src/generated/knowledge.json'),
  ]
  for (const candidate of candidates) {
    if (fs.existsSync(candidate)) return candidate
  }
  throw new Error(
    `Knowledge bundle not found. Run "pnpm run sync-knowledge" in ui/ai-assistant/. Checked: ${candidates.join(', ')}`,
  )
}

export function loadKnowledgeBase(bundlePath: string = defaultKnowledgePath()): KnowledgeBase {
  const raw = fs.readFileSync(bundlePath, 'utf8')
  const bundle = JSON.parse(raw) as KnowledgeBundle
  return createKnowledgeBase(bundle)
}

export function createKnowledgeBase(bundle: KnowledgeBundle): KnowledgeBase {
  const skillNames = Object.keys(bundle.skills ?? {}).sort()
  const docIds = Object.keys(bundle.docs).sort()

  function resolveDocId(input: string): string | null {
    const cleaned = input.trim().replace(/^docs\//, '').replace(/^\//, '')
    if (bundle.docs[cleaned]) return cleaned
    if (bundle.docs[`${cleaned}.md`]) return `${cleaned}.md`
    const lower = cleaned.toLowerCase()
    return (
      docIds.find((id) => id.toLowerCase() === lower || id.toLowerCase() === `${lower}.md`) ??
      docIds.find((id) => id.toLowerCase().endsWith(`/${lower}`) || id.toLowerCase().endsWith(`/${lower}.md`)) ??
      null
    )
  }

  return {
    bundle,

    listSkills() {
      return skillNames
    },

    getSkill(name) {
      const key = name.trim().toLowerCase()
      const resolved =
        skillNames.find((s) => s.toLowerCase() === key) ??
        (key === 'dcl' ? 'specify' : undefined)
      if (!resolved || !bundle.skills[resolved]) {
        return { found: false, available: skillNames }
      }
      return {
        found: true,
        name: resolved,
        content: bundle.skills[resolved],
      }
    },

    listDocIds() {
      return docIds
    },

    readDoc(docId, heading) {
      const resolved = resolveDocId(docId)
      if (!resolved) {
        return {
          found: false,
          message: `Unknown doc '${docId}'. Available docs: ${docIds.join(', ')}`,
        }
      }
      const doc = bundle.docs[resolved]!
      const headings = doc.sections.map((s) => ({
        heading: s.heading,
        slug: s.slug,
        bytes: s.bytes,
      }))

      if (!heading || !heading.trim()) {
        return {
          found: true,
          docId: resolved,
          title: doc.title,
          headings,
        }
      }

      const needle = heading.trim().toLowerCase()
      const matched =
        doc.sections.find((s) => s.slug === needle || s.heading.toLowerCase() === needle) ??
        doc.sections.find((s) => s.slug.includes(needle) || s.heading.toLowerCase().includes(needle))

      if (!matched) {
        return {
          found: false,
          docId: resolved,
          title: doc.title,
          headings,
          message: `Heading '${heading}' not found in ${resolved}.`,
        }
      }

      const MAX_SECTION_CHARS = 16_000
      const content =
        matched.content.length > MAX_SECTION_CHARS
          ? `${matched.content.slice(0, MAX_SECTION_CHARS)}\n\n[truncated at ${MAX_SECTION_CHARS} chars]`
          : matched.content

      return {
        found: true,
        docId: resolved,
        title: doc.title,
        content,
      }
    },

    listExamples() {
      return bundle.examples.map((e) => ({ name: e.name, filename: e.filename }))
    },

    getExample(name) {
      const needle = name.trim().toLowerCase().replace(/\.dc$/, '')
      return (
        bundle.examples.find(
          (e) => e.name.toLowerCase() === needle || e.filename.toLowerCase() === `${needle}.dc`,
        ) ??
        bundle.examples.find((e) => e.name.toLowerCase().includes(needle)) ??
        null
      )
    },
  }
}
