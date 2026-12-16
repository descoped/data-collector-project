import * as React from 'react'
import { CodeBlock } from '@/components/shared/CodeBlock'

/**
 * Pure-React markdown renderer (ZERO dangerouslySetInnerHTML, FR-47).
 * Safely renders prose, inline code, bold, bullet/numbered lists, headings,
 * and fenced code blocks through plain text nodes and CodeBlock.
 */

function renderInline(text: string): React.ReactNode[] {
  const nodes: React.ReactNode[] = []
  const tokenRe = /(`[^`]+`|\*\*[^*]+\*\*)/g
  let lastIndex = 0
  let match: RegExpExecArray | null
  let key = 0

  while ((match = tokenRe.exec(text)) !== null) {
    if (match.index > lastIndex) {
      nodes.push(text.slice(lastIndex, match.index))
    }
    const token = match[0]
    if (token.startsWith('`') && token.endsWith('`')) {
      nodes.push(
        <code
          key={key++}
          className="rounded bg-muted px-1 py-0.5 font-mono text-[0.82em] text-foreground break-words"
        >
          {token.slice(1, -1)}
        </code>,
      )
    } else if (token.startsWith('**') && token.endsWith('**')) {
      nodes.push(
        <strong key={key++} className="font-semibold text-foreground">
          {token.slice(2, -2)}
        </strong>,
      )
    }
    lastIndex = match.index + token.length
  }
  if (lastIndex < text.length) {
    nodes.push(text.slice(lastIndex))
  }
  return nodes
}

interface ParsedBlock {
  readonly kind: 'code' | 'heading' | 'ul' | 'ol' | 'p'
  readonly text: string
  readonly lang?: string
  readonly items?: readonly string[]
}

function parseBlocks(markdown: string): ParsedBlock[] {
  const lines = markdown.replace(/\r\n/g, '\n').split('\n')
  const blocks: ParsedBlock[] = []
  let i = 0

  while (i < lines.length) {
    const line = lines[i] ?? ''

    // Fenced code block
    const fence = /^```([A-Za-z0-9_-]*)\s*$/.exec(line.trim())
    if (fence) {
      const lang = fence[1] || undefined
      const codeLines: string[] = []
      i += 1
      while (i < lines.length && !(lines[i] ?? '').trim().startsWith('```')) {
        codeLines.push(lines[i] ?? '')
        i += 1
      }
      if (i < lines.length) i += 1
      blocks.push({ kind: 'code', lang, text: codeLines.join('\n') })
      continue
    }

    if (line.trim() === '') {
      i += 1
      continue
    }

    // Heading
    const heading = /^#{1,4}\s+(.+)$/.exec(line.trim())
    if (heading) {
      blocks.push({ kind: 'heading', text: heading[1] ?? '' })
      i += 1
      continue
    }

    // Unordered list
    if (/^\s*[-*]\s+/.test(line)) {
      const items: string[] = []
      while (i < lines.length && /^\s*[-*]\s+/.test(lines[i] ?? '')) {
        items.push((lines[i] ?? '').replace(/^\s*[-*]\s+/, ''))
        i += 1
      }
      blocks.push({ kind: 'ul', text: '', items })
      continue
    }

    // Ordered list
    if (/^\s*\d+\.\s+/.test(line)) {
      const items: string[] = []
      while (i < lines.length && /^\s*\d+\.\s+/.test(lines[i] ?? '')) {
        items.push((lines[i] ?? '').replace(/^\s*\d+\.\s+/, ''))
        i += 1
      }
      blocks.push({ kind: 'ol', text: '', items })
      continue
    }

    // Paragraph
    const para: string[] = [line]
    i += 1
    while (
      i < lines.length &&
      (lines[i] ?? '').trim() !== '' &&
      !(lines[i] ?? '').trim().startsWith('```') &&
      !/^#{1,4}\s+/.test((lines[i] ?? '').trim()) &&
      !/^\s*[-*]\s+/.test(lines[i] ?? '') &&
      !/^\s*\d+\.\s+/.test(lines[i] ?? '')
    ) {
      para.push(lines[i] ?? '')
      i += 1
    }
    blocks.push({ kind: 'p', text: para.join('\n') })
  }

  return blocks
}

export function MarkdownView({ content }: { content: string }) {
  const blocks = React.useMemo(() => parseBlocks(content), [content])

  return (
    <div className="space-y-2.5 text-sm leading-relaxed text-foreground break-words">
      {blocks.map((block, idx) => {
        switch (block.kind) {
          case 'heading':
            return (
              <h4 key={idx} className="text-sm font-semibold text-foreground pt-1">
                {renderInline(block.text)}
              </h4>
            )
          case 'code':
            return (
              <CodeBlock
                key={idx}
                text={block.text}
                label={block.lang ? `${block.lang} snippet` : 'Code snippet'}
                maxHeightClass="max-h-72"
              />
            )
          case 'ul':
            return (
              <ul key={idx} className="list-disc space-y-1 pl-5">
                {(block.items ?? []).map((item, j) => (
                  <li key={j}>{renderInline(item)}</li>
                ))}
              </ul>
            )
          case 'ol':
            return (
              <ol key={idx} className="list-decimal space-y-1 pl-5">
                {(block.items ?? []).map((item, j) => (
                  <li key={j}>{renderInline(item)}</li>
                ))}
              </ol>
            )
          case 'p':
            return (
              <p key={idx} className="whitespace-pre-wrap">
                {renderInline(block.text)}
              </p>
            )
        }
      })}
    </div>
  )
}
