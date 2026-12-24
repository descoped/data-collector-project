import { randomUUID } from 'node:crypto'

export type UploadedDocKind = 'openapi' | 'odata' | 'asciidoc' | 'markdown' | 'json-sample' | 'xml-sample' | 'text'

export interface UploadedDoc {
  readonly id: string
  readonly name: string
  readonly kind: UploadedDocKind
  readonly content: string
  readonly sizeBytes: number
  readonly createdAt: number
}

export interface UploadedDocMeta {
  readonly docId: string
  readonly name: string
  readonly kind: UploadedDocKind
  readonly sizeBytes: number
  readonly summary: string
}

const MAX_DOCS = 50
const MAX_DOC_BYTES = 16 * 1024 * 1024
const DOC_TTL_MS = 30 * 60_000

export function detectDocKind(filename: string, content: string): UploadedDocKind {
  const lower = filename.toLowerCase()
  const head = content.slice(0, 4096)
  if (lower.endsWith('.adoc') || lower.endsWith('.asciidoc')) return 'asciidoc'
  if (lower.endsWith('.md') || lower.endsWith('.markdown')) return 'markdown'
  if (/\bopenapi\s*:\s*["']?3\./.test(head) || /"openapi"\s*:\s*"3\./.test(head)) return 'openapi'
  if (/<edmx:Edmx\b/i.test(head) || /<Schema\b[^>]*odata/i.test(head)) return 'odata'
  if (lower.endsWith('.yaml') || lower.endsWith('.yml')) return 'openapi'
  if (lower.endsWith('.json') || head.trimStart().startsWith('{') || head.trimStart().startsWith('[')) {
    return 'json-sample'
  }
  if (lower.endsWith('.xml') || head.trimStart().startsWith('<')) return 'xml-sample'
  return 'text'
}

function summarizeJsonSample(content: string): string {
  try {
    const parsed: unknown = JSON.parse(content)
    if (Array.isArray(parsed)) {
      const first = parsed[0]
      const keys =
        first && typeof first === 'object' && !Array.isArray(first)
          ? Object.keys(first as Record<string, unknown>).slice(0, 12).join(', ')
          : typeof first
      return `JSON array (${parsed.length} items; element keys: ${keys})`
    }
    if (parsed && typeof parsed === 'object') {
      const obj = parsed as Record<string, unknown>
      const keys = Object.keys(obj).slice(0, 16)
      return `JSON object (top-level keys: ${keys.join(', ')})`
    }
    return `JSON ${typeof parsed}`
  } catch {
    return 'JSON text (unparsed)'
  }
}

function summarizeDoc(kind: UploadedDocKind, content: string): string {
  switch (kind) {
    case 'openapi': {
      const paths = [...content.matchAll(/^\s{2}(\/[^\s:]+)\s*:/gm)].map((m) => m[1]).slice(0, 12)
      const jsonPaths = [...content.matchAll(/"(\/[^"\\]+)"\s*:\s*\{/g)].map((m) => m[1]).slice(0, 12)
      const list = paths.length > 0 ? paths : jsonPaths
      return list.length > 0 ? `OpenAPI spec (${list.length}+ paths: ${list.join(', ')})` : 'OpenAPI specification'
    }
    case 'odata': {
      const sets = [...content.matchAll(/<EntitySet\b[^>]*Name="([^"]+)"/g)].map((m) => m[1]).slice(0, 12)
      return sets.length > 0 ? `OData $metadata (EntitySets: ${sets.join(', ')})` : 'OData $metadata XML'
    }
    case 'asciidoc': {
      const headings = [...content.matchAll(/^==+\s+(.+)$/gm)].map((m) => m[1]?.trim()).slice(0, 8)
      return headings.length > 0 ? `AsciiDoc (${headings.join(' · ')})` : 'AsciiDoc documentation'
    }
    case 'markdown': {
      const headings = [...content.matchAll(/^#{1,3}\s+(.+)$/gm)].map((m) => m[1]?.trim()).slice(0, 8)
      return headings.length > 0 ? `Markdown (${headings.join(' · ')})` : 'Markdown documentation'
    }
    case 'json-sample':
      return summarizeJsonSample(content)
    case 'xml-sample': {
      const root = content.match(/<([A-Za-z_][\w:.-]*)\b/)?.[1]
      return root ? `XML sample (root <${root}>)` : 'XML sample'
    }
    case 'text':
      return `Text document (${content.split('\n').length} lines)`
  }
}

export class EphemeralDocStore {
  readonly #docs = new Map<string, UploadedDoc>()

  #prune(): void {
    const cutoff = Date.now() - DOC_TTL_MS
    for (const [id, doc] of this.#docs) {
      if (doc.createdAt < cutoff) {
        this.#docs.delete(id)
      }
    }
    while (this.#docs.size >= MAX_DOCS) {
      const oldestKey = this.#docs.keys().next().value
      if (!oldestKey) break
      this.#docs.delete(oldestKey)
    }
  }

  add(name: string, content: string): UploadedDocMeta {
    const sizeBytes = Buffer.byteLength(content, 'utf8')
    if (sizeBytes === 0) {
      throw new Error('Uploaded document is empty')
    }
    if (sizeBytes > MAX_DOC_BYTES) {
      throw new Error('Uploaded document exceeds the 16 MiB limit')
    }
    this.#prune()
    const cleanName = name.replace(/[^\w.\- /]/g, '_').slice(0, 120) || 'document.txt'
    const kind = detectDocKind(cleanName, content)
    const id = randomUUID()
    const doc: UploadedDoc = {
      id,
      name: cleanName,
      kind,
      content,
      sizeBytes,
      createdAt: Date.now(),
    }
    this.#docs.set(id, doc)
    return {
      docId: id,
      name: cleanName,
      kind,
      sizeBytes,
      summary: summarizeDoc(kind, content),
    }
  }

  get(id: string): UploadedDoc | null {
    const doc = this.#docs.get(id)
    if (!doc) return null
    if (Date.now() - doc.createdAt > DOC_TTL_MS) {
      this.#docs.delete(id)
      return null
    }
    return doc
  }

  delete(id: string): boolean {
    return this.#docs.delete(id)
  }

  clear(): void {
    this.#docs.clear()
  }

  /**
   * Returns a bounded, structural slice of an uploaded document so large OpenAPI,
   * OData, AsciiDoc, Markdown, or JSON/XML samples never blow the LLM context window.
   */
  inspect(
    id: string,
    options?: {
      readonly query?: string
      readonly section?: string
      readonly maxChars?: number
    },
  ): Record<string, unknown> {
    const doc = this.get(id)
    if (!doc) {
      return { found: false, message: `Document '${id}' not found or expired.` }
    }
    const maxChars = Math.min(Math.max(options?.maxChars ?? 12_000, 500), 24_000)

    if (options?.query && options.query.trim().length > 0) {
      const needle = options.query.trim().toLowerCase()
      const lines = doc.content.split('\n')
      const matches: string[] = []
      let usedChars = 0
      for (let i = 0; i < lines.length; i++) {
        if (lines[i]!.toLowerCase().includes(needle)) {
          const start = Math.max(0, i - 3)
          const end = Math.min(lines.length, i + 12)
          const snippet = `L${start + 1}-L${end}:\n${lines.slice(start, end).join('\n')}`
          if (usedChars + snippet.length > maxChars) break
          matches.push(snippet)
          usedChars += snippet.length
          i = end - 1
        }
      }
      return {
        found: true,
        docId: doc.id,
        name: doc.name,
        kind: doc.kind,
        sizeBytes: doc.sizeBytes,
        matchCount: matches.length,
        excerpt: matches.length > 0 ? matches.join('\n---\n') : `No lines matching '${options.query}'.`,
      }
    }

    if (options?.section && options.section.trim().length > 0) {
      const needle = options.section.trim().toLowerCase()
      const lines = doc.content.split('\n')
      const startIdx = lines.findIndex((l) => l.toLowerCase().includes(needle))
      if (startIdx >= 0) {
        const excerpt = lines.slice(startIdx).join('\n').slice(0, maxChars)
        return {
          found: true,
          docId: doc.id,
          name: doc.name,
          kind: doc.kind,
          startLine: startIdx + 1,
          excerpt,
        }
      }
    }

    const truncated = doc.content.length > maxChars
    return {
      found: true,
      docId: doc.id,
      name: doc.name,
      kind: doc.kind,
      sizeBytes: doc.sizeBytes,
      summary: summarizeDoc(doc.kind, doc.content),
      truncated,
      excerpt: truncated
        ? `${doc.content.slice(0, maxChars)}\n\n[truncated; use query or section to inspect deeper parts]`
        : doc.content,
    }
  }
}
