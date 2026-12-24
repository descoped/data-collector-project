import * as React from 'react'
import { Textarea } from '@/components/ui/textarea'
import type { Diagnostic } from '@/api/types'
import { themeManager, type ResolvedTheme } from '@/lib/theme'
import type { SpecEditorHandle } from './MonacoSpecEditor'
import { lineColumnToOffset } from './uses-helper'

export type { SpecEditorHandle }

const LazyMonacoSpecEditor = React.lazy(() => import('./MonacoSpecEditor'))

function isJsdomEnvironment(): boolean {
  return typeof navigator !== 'undefined' && /jsdom/i.test(navigator.userAgent)
}

export interface SpecEditorProps {
  value: string
  onChange: (next: string) => void
  diagnostics: Diagnostic[]
  ariaLabel?: string
  forcePlainMode?: boolean
  /** Fill the height of the parent, which then decides it. */
  fill?: boolean
  /** Show the text without letting it be changed. */
  readOnly?: boolean
}

export const SpecEditor = React.forwardRef<SpecEditorHandle, SpecEditorProps>(function SpecEditor(
  { value, onChange, diagnostics, ariaLabel = 'Specification text', forcePlainMode, fill, readOnly },
  ref,
) {
  const [resolvedTheme, setResolvedTheme] = React.useState<ResolvedTheme>(() => themeManager.getResolved())
  const monacoRef = React.useRef<SpecEditorHandle | null>(null)
  const textareaRef = React.useRef<HTMLTextAreaElement | null>(null)
  const usePlainTextarea = forcePlainMode ?? isJsdomEnvironment()

  React.useEffect(() => {
    return themeManager.subscribe((_pref, resolved) => {
      setResolvedTheme(resolved)
    })
  }, [])

  React.useImperativeHandle(
    ref,
    () => ({
      revealPosition(line: number, column = 1) {
        if (!usePlainTextarea && monacoRef.current) {
          monacoRef.current.revealPosition(line, column)
          return
        }
        const el = textareaRef.current
        if (!el) return
        const offset = lineColumnToOffset(value, line, column)
        el.focus()
        el.setSelectionRange(offset, offset)
      },
      focus() {
        if (!usePlainTextarea && monacoRef.current) {
          monacoRef.current.focus()
          return
        }
        textareaRef.current?.focus()
      },
      applyEdit(nextText: string) {
        if (!usePlainTextarea && monacoRef.current) {
          monacoRef.current.applyEdit(nextText)
          return
        }
        onChange(nextText)
        textareaRef.current?.focus()
      },
      getSelectionInfo() {
        if (!usePlainTextarea && monacoRef.current) {
          return monacoRef.current.getSelectionInfo()
        }
        const el = textareaRef.current
        if (!el) return null
        const start = el.selectionStart ?? 0
        const end = el.selectionEnd ?? start
        const prefix = value.slice(0, start)
        const lines = prefix.split('\n')
        return {
          line: lines.length,
          column: (lines[lines.length - 1]?.length ?? 0) + 1,
          selectedText: end > start ? value.slice(start, end).slice(0, 4000) : '',
        }
      },
    }),
    [usePlainTextarea, value, onChange],
  )

  const plainTextarea = (
    <Textarea
      ref={textareaRef}
      aria-label={ariaLabel}
      value={value}
      onChange={(event) => onChange(event.target.value)}
      readOnly={readOnly}
      spellCheck={false}
      placeholder={'specification MySpec "Collect items" {\n  uses api 1, jq 1\n  topic "my-topic"\n}'}
      className={
        fill
          ? 'h-full w-full resize-none rounded-none border-0 font-mono text-[0.8125rem] leading-relaxed'
          : 'h-[24rem] w-full resize-y font-mono text-xs leading-relaxed sm:h-[28rem]'
      }
    />
  )

  if (usePlainTextarea) {
    return plainTextarea
  }

  return (
    <React.Suspense fallback={plainTextarea}>
      <LazyMonacoSpecEditor
        ref={monacoRef}
        value={value}
        onChange={onChange}
        diagnostics={diagnostics}
        theme={resolvedTheme}
        ariaLabel={ariaLabel}
        fill={fill}
        readOnly={readOnly}
      />
    </React.Suspense>
  )
})
