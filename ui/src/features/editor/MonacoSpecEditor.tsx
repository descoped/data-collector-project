import * as React from 'react'
import * as monaco from 'monaco-editor'
import type { Diagnostic } from '@/api/types'
import type { ResolvedTheme } from '@/lib/theme'
import { DARK_THEME_ID, ensureDcLanguageRegistered, LIGHT_THEME_ID } from './monaco-dc'
import { isQueryDiagnostic } from './uses-helper'

export interface SpecEditorSelectionInfo {
  readonly line: number
  readonly column: number
  readonly selectedText: string
}

export interface SpecEditorHandle {
  revealPosition: (line: number, column?: number) => void
  focus: () => void
  applyEdit: (nextText: string) => void
  getSelectionInfo: () => SpecEditorSelectionInfo | null
}

export interface MonacoSpecEditorProps {
  value: string
  onChange: (next: string) => void
  diagnostics: Diagnostic[]
  theme: ResolvedTheme
  ariaLabel?: string
  /** Fill the height of the parent, which then decides it. */
  fill?: boolean
  /** Show the text without letting it be changed. */
  readOnly?: boolean
}

function toMonacoMarkers(
  model: monaco.editor.ITextModel,
  diagnostics: Diagnostic[],
): monaco.editor.IMarkerData[] {
  const lineCount = Math.max(1, model.getLineCount())
  return diagnostics.map((diag) => {
    const rawLine = diag.line ?? 1
    const line = Math.min(Math.max(1, rawLine), lineCount)
    const lineMaxCol = model.getLineMaxColumn(line)
    const rawCol = diag.column ?? 1
    const startCol = Math.min(Math.max(1, rawCol), lineMaxCol)
    const approximate = isQueryDiagnostic(diag)
    const endCol = approximate || diag.column === null ? lineMaxCol : Math.min(lineMaxCol, startCol + 12)
    const message = approximate
      ? `[${diag.code}] ${diag.message} (Query error position is approximate.)`
      : `[${diag.code}] ${diag.message}`

    return {
      severity:
        diag.severity === 'WARNING' ? monaco.MarkerSeverity.Warning : monaco.MarkerSeverity.Error,
      code: diag.code,
      source: 'dc',
      message,
      startLineNumber: line,
      startColumn: approximate ? 1 : startCol,
      endLineNumber: line,
      endColumn: Math.max(endCol, startCol + 1),
    }
  })
}

export const MonacoSpecEditor = React.forwardRef<SpecEditorHandle, MonacoSpecEditorProps>(
  function MonacoSpecEditor({ value, onChange, diagnostics, theme, ariaLabel = 'Specification text', fill, readOnly = false }, ref) {
    const containerRef = React.useRef<HTMLDivElement | null>(null)
    const editorRef = React.useRef<monaco.editor.IStandaloneCodeEditor | null>(null)
    const onChangeRef = React.useRef(onChange)
    const valueRef = React.useRef(value)
    const diagnosticsRef = React.useRef(diagnostics)
    const themeRef = React.useRef(theme)
    const suppressChangeRef = React.useRef(false)
    const [ready, setReady] = React.useState(false)

    onChangeRef.current = onChange
    valueRef.current = value
    diagnosticsRef.current = diagnostics
    themeRef.current = theme

    React.useImperativeHandle(
      ref,
      () => ({
        revealPosition(line: number, column = 1) {
          const instance = editorRef.current
          if (!instance) return
          const model = instance.getModel()
          const maxLine = model ? model.getLineCount() : line
          const clampedLine = Math.min(Math.max(1, line), Math.max(1, maxLine))
          const clampedCol = Math.max(1, column)
          instance.revealPositionInCenter({ lineNumber: clampedLine, column: clampedCol })
          instance.setPosition({ lineNumber: clampedLine, column: clampedCol })
          instance.focus()
        },
        focus() {
          editorRef.current?.focus()
        },
        applyEdit(nextText: string) {
          const instance = editorRef.current
          const model = instance?.getModel()
          if (!instance || !model) {
            onChangeRef.current(nextText)
            return
          }
          instance.pushUndoStop()
          instance.executeEdits('ai-assistant', [
            {
              range: model.getFullModelRange(),
              text: nextText,
              forceMoveMarkers: true,
            },
          ])
          instance.pushUndoStop()
          instance.focus()
        },
        getSelectionInfo() {
          const instance = editorRef.current
          if (!instance) return null
          const pos = instance.getPosition()
          const model = instance.getModel()
          const sel = instance.getSelection()
          const selectedText = model && sel && !sel.isEmpty() ? model.getValueInRange(sel).slice(0, 4000) : ''
          return {
            line: pos?.lineNumber ?? 1,
            column: pos?.column ?? 1,
            selectedText,
          }
        },
      }),
      [],
    )

    React.useEffect(() => {
      let disposed = false
      let changeSub: monaco.IDisposable | null = null

      void ensureDcLanguageRegistered().then(() => {
        if (disposed || !containerRef.current) return

        const themeName = themeRef.current === 'dark' ? DARK_THEME_ID : LIGHT_THEME_ID
        monaco.editor.setTheme(themeName)

        const instance = monaco.editor.create(containerRef.current, {
          value: valueRef.current,
          language: 'dc',
          theme: themeName,
          ariaLabel,
          automaticLayout: true,
          minimap: { enabled: false },
          scrollBeyondLastLine: false,
          wordWrap: 'on',
          lineNumbers: 'on',
          renderLineHighlight: 'line',
          tabSize: 2,
          insertSpaces: true,
          fontSize: 13,
          lineHeight: 20,
          fontFamily: '"IBM Plex Mono", ui-monospace, SFMono-Regular, Menlo, monospace',
          // FR-22: completion and hover stay hidden until the backend supports position-aware endpoints.
          quickSuggestions: false,
          suggestOnTriggerCharacters: false,
          wordBasedSuggestions: 'off',
          hover: { enabled: 'on' },
          padding: { top: 10, bottom: 10 },
          readOnly,
          domReadOnly: readOnly,
        })

        editorRef.current = instance
        setReady(true)

        const model = instance.getModel()
        if (model) {
          monaco.editor.setModelMarkers(model, 'dc-validate', toMonacoMarkers(model, diagnosticsRef.current))
        }

        changeSub = instance.onDidChangeModelContent(() => {
          if (suppressChangeRef.current) return
          onChangeRef.current(instance.getValue())
        })
      })

      return () => {
        disposed = true
        changeSub?.dispose()
        if (editorRef.current) {
          const model = editorRef.current.getModel()
          editorRef.current.dispose()
          model?.dispose()
          editorRef.current = null
        }
      }
    }, [ariaLabel, readOnly])

    React.useEffect(() => {
      const instance = editorRef.current
      if (!instance) return
      if (instance.getValue() !== value) {
        suppressChangeRef.current = true
        instance.setValue(value)
        suppressChangeRef.current = false
      }
    }, [value, ready])

    React.useEffect(() => {
      const instance = editorRef.current
      if (!instance) return
      const model = instance.getModel()
      if (!model) return
      monaco.editor.setModelMarkers(model, 'dc-validate', toMonacoMarkers(model, diagnostics))
    }, [diagnostics, ready])

    React.useEffect(() => {
      if (!ready) return
      monaco.editor.setTheme(theme === 'dark' ? DARK_THEME_ID : LIGHT_THEME_ID)
    }, [theme, ready])

    return (
      <div
        ref={containerRef}
        data-testid="monaco-spec-editor"
        className={
          fill
            ? 'h-full w-full min-w-0 overflow-hidden bg-card'
            : 'h-[24rem] w-full min-w-0 overflow-hidden rounded-md border border-input bg-card sm:h-[28rem]'
        }
      />
    )
  },
)

export default MonacoSpecEditor
