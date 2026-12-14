import type { Diagnostic } from '@/api/types'

export const MAX_SPEC_BYTES = 16 * 1024 * 1024

export function getUtf8ByteLength(text: string): number {
  return new TextEncoder().encode(text).length
}

export function isQueryDiagnostic(diagnostic: Pick<Diagnostic, 'code'>): boolean {
  return diagnostic.code.startsWith('query.')
}

export function downloadSpecificationFile(name: string, text: string): void {
  const safeBase = (name.trim() || 'specification').replace(/[^A-Za-z0-9_.-]+/g, '-')
  const filename = safeBase.endsWith('.dc') ? safeBase : `${safeBase}.dc`
  const blob = new Blob([text], { type: 'text/plain;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  document.body.appendChild(link)
  link.click()
  link.remove()
  URL.revokeObjectURL(url)
}

/**
 * Inserts or updates a feature entry on the specification's `uses` line (FR-21).
 * Never adds `core` (every specification is implicitly core).
 */
export function insertOrUpdateUses(text: string, feature: string, version: string): string {
  const cleanFeature = feature.trim()
  const cleanVersion = version.trim()
  if (!cleanFeature || !cleanVersion || cleanFeature === 'core') {
    return text
  }

  const lines = text.split(/\r?\n/)
  const usesLineIndex = lines.findIndex((line) => /^\s*uses\s+/.test(line))

  if (usesLineIndex >= 0) {
    const line = lines[usesLineIndex]!
    const match = line.match(/^(\s*uses\s+)(.+?)((\s*\/\/.*)?)$/)
    if (match) {
      const prefix = match[1]!
      const body = match[2]!
      const trailingComment = match[3] ?? ''
      const entries = body
        .split(',')
        .map((part) => part.trim())
        .filter(Boolean)

      let updated = false
      const nextEntries = entries.map((entry) => {
        const entryMatch = entry.match(/^([A-Za-z_][A-Za-z0-9_-]*)\s+([0-9]+(?:\.[0-9]+)?)$/)
        if (entryMatch && entryMatch[1] === cleanFeature) {
          updated = true
          return `${cleanFeature} ${cleanVersion}`
        }
        return entry
      })

      if (!updated) {
        nextEntries.push(`${cleanFeature} ${cleanVersion}`)
      }

      lines[usesLineIndex] = `${prefix}${nextEntries.join(', ')}${trailingComment}`
      return lines.join('\n')
    }
  }

  const specLineIndex = lines.findIndex((line) => /^\s*specification\b.*\{\s*(?:\/\/.*)?$/.test(line))
  if (specLineIndex >= 0) {
    lines.splice(specLineIndex + 1, 0, `  uses ${cleanFeature} ${cleanVersion}`)
    return lines.join('\n')
  }

  if (text.trim().length === 0) {
    return `specification NewSpec "New specification" {\n  uses ${cleanFeature} ${cleanVersion}\n  topic "new-topic"\n}\n`
  }

  return `uses ${cleanFeature} ${cleanVersion}\n${text}`
}

/**
 * Inserts a language word or snippet into the specification text (FR-21).
 */
export function insertWordSnippet(text: string, snippet: string): string {
  const cleanSnippet = snippet.trim()
  if (!cleanSnippet) return text
  if (text.trim().length === 0) {
    return `${cleanSnippet}\n`
  }
  const lines = text.split(/\r?\n/)
  for (let i = lines.length - 1; i >= 0; i--) {
    if (lines[i]!.trim() === '}') {
      lines.splice(i, 0, `  ${cleanSnippet}`)
      return lines.join('\n')
    }
  }
  return `${text.replace(/\s*$/, '')}\n${cleanSnippet}\n`
}

/**
 * Converts a 1-based line and column into a 0-based character offset for textarea selection.
 */
export function lineColumnToOffset(text: string, line: number, column: number): number {
  const targetLine = Math.max(1, line)
  const targetCol = Math.max(1, column)
  const lines = text.split('\n')
  let offset = 0
  for (let i = 0; i < Math.min(targetLine - 1, lines.length); i++) {
    offset += lines[i]!.length + 1
  }
  const currentLineLen = lines[targetLine - 1]?.length ?? 0
  return offset + Math.min(targetCol - 1, currentLineLen)
}
