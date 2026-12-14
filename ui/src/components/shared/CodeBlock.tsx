import { cn } from '@/lib/cn'

export interface CodeBlockProps {
  text: string
  label?: string
  maxHeightClass?: string
  className?: string
}

/**
 * Plain-text-only code and payload display (FR-47).
 * Always renders text through React text nodes; never HTML.
 */
export function CodeBlock({ text, label, maxHeightClass = 'max-h-80', className }: CodeBlockProps) {
  return (
    <div className={cn('min-w-0 rounded-md border border-border bg-muted/60', className)}>
      {label ? (
        <div className="border-b border-border px-3 py-1.5 text-xs font-medium text-muted-foreground">{label}</div>
      ) : null}
      <pre className={cn('overflow-auto p-3 font-mono text-xs leading-relaxed text-foreground whitespace-pre-wrap break-words', maxHeightClass)}>
        <code>{text}</code>
      </pre>
    </div>
  )
}
