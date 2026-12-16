import * as React from 'react'
import * as monaco from 'monaco-editor'
import { DARK_THEME_ID, ensureDcLanguageRegistered, LIGHT_THEME_ID } from '@/features/editor/monaco-dc'
import type { ResolvedTheme } from '@/lib/theme'

export interface MonacoDiffPaneProps {
  original: string
  modified: string
  theme: ResolvedTheme
}

export default function MonacoDiffPane({ original, modified, theme }: MonacoDiffPaneProps) {
  const containerRef = React.useRef<HTMLDivElement | null>(null)
  const diffRef = React.useRef<monaco.editor.IStandaloneDiffEditor | null>(null)

  React.useEffect(() => {
    let disposed = false

    void ensureDcLanguageRegistered().then(() => {
      if (disposed || !containerRef.current) return
      const themeName = theme === 'dark' ? DARK_THEME_ID : LIGHT_THEME_ID
      monaco.editor.setTheme(themeName)

      const originalModel = monaco.editor.createModel(original, 'dc')
      const modifiedModel = monaco.editor.createModel(modified, 'dc')

      const diffEditor = monaco.editor.createDiffEditor(containerRef.current, {
        readOnly: true,
        automaticLayout: true,
        renderSideBySide: true,
        minimap: { enabled: false },
        scrollBeyondLastLine: false,
        wordWrap: 'on',
        fontSize: 12,
        lineHeight: 19,
        fontFamily: '"JetBrains Mono", ui-monospace, SFMono-Regular, Menlo, monospace',
      })
      diffEditor.setModel({ original: originalModel, modified: modifiedModel })
      diffRef.current = diffEditor
    })

    return () => {
      disposed = true
      if (diffRef.current) {
        const models = diffRef.current.getModel()
        diffRef.current.dispose()
        models?.original?.dispose()
        models?.modified?.dispose()
        diffRef.current = null
      }
    }
  }, [original, modified, theme])

  return (
    <div
      ref={containerRef}
      data-testid="monaco-diff-editor"
      className="h-[26rem] w-full min-w-0 overflow-hidden rounded-md border border-border bg-card"
    />
  )
}
