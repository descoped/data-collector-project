import * as React from 'react'
import * as monaco from 'monaco-editor'
import EditorWorker from 'monaco-editor/editor/editor.worker?worker'
import { shikiToMonaco } from '@shikijs/monaco'
import { createHighlighterCore, type HighlighterCore } from 'shiki/core'
import { createJavaScriptRegexEngine } from 'shiki/engine/javascript'
import githubDarkHighContrast from 'shiki/themes/github-dark-high-contrast.mjs'
import githubLightHighContrast from 'shiki/themes/github-light-high-contrast.mjs'
import type { Diagnostic } from '@/api/types'
import { DC_GRAMMAR, PLUGIN_GRAMMARS } from '@/generated/grammars'
import type { ResolvedTheme } from '@/lib/theme'
import { isQueryDiagnostic } from './uses-helper'

export interface SpecEditorHandle {
  revealPosition: (line: number, column?: number) => void
  focus: () => void
}

export interface MonacoSpecEditorProps {
  value: string
  onChange: (next: string) => void
  diagnostics: Diagnostic[]
  theme: ResolvedTheme
  ariaLabel?: string
}

const LIGHT_THEME_ID = 'github-light-high-contrast'
const DARK_THEME_ID = 'github-dark-high-contrast'

let workerConfigured = false
function ensureMonacoWorker(): void {
  if (workerConfigured) return
  workerConfigured = true
  const globalScope = globalThis as typeof globalThis & {
    MonacoEnvironment?: {
      getWorker: (_moduleId: string, _label: string) => Worker
    }
  }
  globalScope.MonacoEnvironment = {
    getWorker() {
      return new EditorWorker()
    },
  }
}

let shikiInitPromise: Promise<HighlighterCore> | null = null

function ensureDcLanguageRegistered(): Promise<HighlighterCore> {
  if (shikiInitPromise) return shikiInitPromise

  shikiInitPromise = (async () => {
    ensureMonacoWorker()

    const alreadyRegistered = monaco.languages.getLanguages().some((lang) => lang.id === 'dc')
    if (!alreadyRegistered) {
      monaco.languages.register({
        id: 'dc',
        extensions: ['.dc'],
        aliases: ['dc', 'dcl', 'Data Collector'],
      })
    }

    const highlighter = await createHighlighterCore({
      themes: [githubLightHighContrast, githubDarkHighContrast],
      langs: [
        DC_GRAMMAR as never,
        ...PLUGIN_GRAMMARS.map((plugin) => plugin.grammar as never),
      ],
      engine: createJavaScriptRegexEngine(),
    })

    shikiToMonaco(highlighter, monaco)
    return highlighter
  })()

  return shikiInitPromise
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
  function MonacoSpecEditor({ value, onChange, diagnostics, theme, ariaLabel = 'Specification text' }, ref) {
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
          fontFamily: '"JetBrains Mono", ui-monospace, SFMono-Regular, Menlo, monospace',
          // FR-22: completion and hover stay hidden until the backend supports position-aware endpoints.
          quickSuggestions: false,
          suggestOnTriggerCharacters: false,
          wordBasedSuggestions: 'off',
          hover: { enabled: 'on' },
          padding: { top: 10, bottom: 10 },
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
    }, [ariaLabel])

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
        className="h-[24rem] w-full min-w-0 overflow-hidden rounded-md border border-input bg-card sm:h-[28rem]"
      />
    )
  },
)

export default MonacoSpecEditor
