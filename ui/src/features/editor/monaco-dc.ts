import * as monaco from 'monaco-editor'
import EditorWorker from 'monaco-editor/editor/editor.worker?worker'
import { shikiToMonaco } from '@shikijs/monaco'
import { createHighlighterCore, type HighlighterCore } from 'shiki/core'
import { createJavaScriptRegexEngine } from 'shiki/engine/javascript'
import githubDarkHighContrast from 'shiki/themes/github-dark-high-contrast.mjs'
import githubLightHighContrast from 'shiki/themes/github-light-high-contrast.mjs'
import { DC_GRAMMAR, PLUGIN_GRAMMARS } from '@/generated/grammars'

/** The light theme's line numbers are 3.2:1 on white, below the 4.5:1 of WCAG AA. */
function readableLineNumbers(theme: typeof githubLightHighContrast): typeof githubLightHighContrast {
  return { ...theme, colors: { ...theme.colors, 'editorLineNumber.foreground': '#616b74' } }
}

export const LIGHT_THEME_ID = 'github-light-high-contrast'
export const DARK_THEME_ID = 'github-dark-high-contrast'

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

export function ensureDcLanguageRegistered(): Promise<HighlighterCore> {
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
      themes: [readableLineNumbers(githubLightHighContrast), githubDarkHighContrast],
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
