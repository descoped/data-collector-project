import { QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createHighlighterCore } from 'shiki/core'
import { createJavaScriptRegexEngine } from 'shiki/engine/javascript'
import githubDarkHighContrast from 'shiki/themes/github-dark-high-contrast.mjs'
import githubLightHighContrast from 'shiki/themes/github-light-high-contrast.mjs'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createQueryClient } from '@/api/queries'
import { tokenStore } from '@/auth/token-store'
import { ACME_GALLERY } from '@/generated/acme-gallery'
import { DC_GRAMMAR, PLUGIN_GRAMMARS } from '@/generated/grammars'
import { sessionStore } from '@/lib/session-store'
import { EditorPage } from './EditorPage'
import { insertOrUpdateUses, insertWordSnippet, lineColumnToOffset } from './uses-helper'

const mockNavigate = vi.fn()

vi.mock('@tanstack/react-router', () => ({
  useNavigate: () => mockNavigate,
  Link: ({
    children,
    to,
    search,
    ...rest
  }: {
    children: React.ReactNode
    to: string
    search?: Record<string, string>
    [key: string]: unknown
  }) => {
    const query = search ? `?${new URLSearchParams(search).toString()}` : ''
    return (
      <a href={`${to}${query}`} {...rest}>
        {children}
      </a>
    )
  },
}))

function renderEditor(props?: React.ComponentProps<typeof EditorPage>) {
  const client = createQueryClient()
  return render(
    <QueryClientProvider client={client}>
      <EditorPage validationDebounceMs={25} forcePlainEditor {...props} />
    </QueryClientProvider>,
  )
}

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

describe('uses-helper & Shiki pure-JS TextMate grammars (FR-17, FR-21)', () => {
  it('inserts, updates, and preserves uses lines without adding core', () => {
    const base = 'specification S "Test" {\n  uses api 1\n  topic "t"\n}\n'
    expect(insertOrUpdateUses(base, 'jq', '1')).toContain('uses api 1, jq 1')
    expect(insertOrUpdateUses(base, 'api', '1.2')).toContain('uses api 1.2')
    expect(insertOrUpdateUses(base, 'core', '1')).toBe(base)

    const noUses = 'specification S "Test" {\n  topic "t"\n}\n'
    expect(insertOrUpdateUses(noUses, 'api', '1')).toBe(
      'specification S "Test" {\n  uses api 1\n  topic "t"\n}\n',
    )

    expect(insertWordSnippet(base, 'debug')).toContain('  debug\n}')
    expect(lineColumnToOffset('abc\ndef\nghi', 2, 3)).toBe(6)
  })

  it('loads dc.tmLanguage.json and all plugin injection grammars with Shiki pure-JS engine (zero WASM)', async () => {
    const highlighter = await createHighlighterCore({
      themes: [githubLightHighContrast, githubDarkHighContrast],
      langs: [
        DC_GRAMMAR as never,
        ...PLUGIN_GRAMMARS.map((plugin) => plugin.grammar as never),
      ],
      engine: createJavaScriptRegexEngine(),
    })

    const sample = [
      '// comment line',
      'specification Demo "Demo" {',
      '  uses api 1, css 1, browser 1, sharepoint 1',
      '  get page "/p" {',
      '    fetch with browser(wait = 2s, selector = "main")',
      "    items css 'article.item' key css 'a::attr(href)' {",
      '      store entry',
      '    }',
      '  }',
      '  sharepoint docs {',
      '    sites all',
      '  }',
      '}',
    ].join('\n')

    const { tokens } = highlighter.codeToTokens(sample, {
      lang: 'dc',
      theme: 'github-light-high-contrast',
    })

    const colors = new Set(tokens.flat().map((t) => t.color).filter(Boolean))
    expect(colors.size).toBeGreaterThanOrEqual(4)
    highlighter.dispose()
  })
})

describe('EditorPage (FR-07, FR-13, FR-18, FR-19, FR-21, FR-23, FR-25, FR-47)', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    mockNavigate.mockReset()
    window.localStorage.clear()
    window.sessionStorage.clear()
    sessionStore.clearAll()
    tokenStore.resetForTests('http://127.0.0.1:9995')
    tokenStore.setCredentials('http://127.0.0.1:9995', 'test-token', false)
  })

  it('validates live, renders diagnostics with language links, notes approximate query places, and jumps cursor on click', async () => {
    const sampleText =
      'specification Bad "Bad" {\n  topic "bad"\n  get x "/x" {\n    items jq \'.[\' key jq \'.id\' {}\n  }\n}\n'
    sessionStore.loadIntoEditor({ text: sampleText, label: 'Bad' })

    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      jsonResponse({
        valid: false,
        diagnostics: [
          {
            severity: 'ERROR',
            code: 'spec.missing-uses',
            address: 'Bad',
            field: null,
            range: null,
            line: 2,
            column: 3,
            message: 'A specification must start with a uses line.',
          },
          {
            severity: 'ERROR',
            code: 'query.syntax',
            address: 'Bad.x.items',
            field: 'query',
            range: null,
            line: 4,
            column: 11,
            message: 'Invalid jq expression.',
          },
        ],
      }),
    )

    const user = userEvent.setup()
    renderEditor()

    expect(await screen.findByText('Invalid')).toBeInTheDocument()
    expect(
      screen.getByText(/A query error's place is approximate/i),
    ).toBeInTheDocument()

    // FR-19: Diagnostic code links to /language?code=spec.missing-uses
    const codeLink = screen.getByRole('link', { name: 'spec.missing-uses' })
    expect(codeLink).toHaveAttribute('href', '/language?code=spec.missing-uses')

    // FR-07: Clicking diagnostic jumps editor cursor to line 2, column 3
    await user.click(screen.getByRole('button', { name: /Line 2, col 3/i }))
    const editorTextarea = screen.getByLabelText('Specification text') as HTMLTextAreaElement
    expect(document.activeElement).toBe(editorTextarea)
    expect(editorTextarea.selectionStart).toBe(lineColumnToOffset(sampleText, 2, 3))
  })

  it('shows "Valid, with warnings" when valid with warnings and "Valid" when clean', async () => {
    const sampleText = ACME_GALLERY.find((e) => e.id === 'acme-orders')!.text
    sessionStore.loadIntoEditor({ text: sampleText, label: 'acme-orders' })

    const fetchSpy = vi
      .spyOn(globalThis, 'fetch')
      .mockResolvedValueOnce(
        jsonResponse({
          valid: true,
          diagnostics: [
            {
              severity: 'WARNING',
              code: 'check.unused-parameter',
              address: 'AcmeOrders',
              field: null,
              range: null,
              line: 3,
              column: 3,
              message: 'Parameter is unused.',
            },
          ],
        }),
      )
      .mockResolvedValueOnce(jsonResponse({ valid: true, diagnostics: [] }))

    const user = userEvent.setup()
    renderEditor()

    expect(await screen.findByText('Valid, with warnings')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: /^Check$/i }))
    expect(await screen.findByText('Valid')).toBeInTheDocument()
    expect(fetchSpy).toHaveBeenCalledTimes(2)
  })

  it('opens the Acme gallery listing all 11 bundled specs and pairs saved answers into Dry run (FR-13)', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(jsonResponse({ valid: true, diagnostics: [] }))
    const user = userEvent.setup()
    renderEditor()

    await user.click(screen.getByRole('button', { name: /Acme gallery/i }))
    const list = await screen.findByRole('list', { name: /Acme specifications/i })
    const items = within(list).getAllByRole('listitem')
    expect(items).toHaveLength(11)

    const ordersRow = items.find((item) => within(item).queryByText('acme-orders'))!
    await user.click(within(ordersRow).getByRole('button', { name: 'Open' }))

    await waitFor(() => {
      expect(sessionStore.getEditorDraft().label).toBe('acme-orders')
    })
    expect(sessionStore.getEditorDraft().savedAnswers.length).toBeGreaterThan(0)

    await user.click(screen.getByRole('tab', { name: 'Dry run' }))
    expect(screen.getByLabelText(/Paired Acme answer/i)).toBeInTheDocument()
  })

  it('saves and manages specifications in memory only with tab-loss warning (FR-25, FR-47)', async () => {
    const sampleText = ACME_GALLERY.find((e) => e.id === 'acme-orders')!.text
    sessionStore.loadIntoEditor({ text: sampleText, label: 'acme-orders' })
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(jsonResponse({ valid: true, diagnostics: [] }))

    const user = userEvent.setup()
    renderEditor()

    await user.click(screen.getByRole('button', { name: /Session library/i }))
    expect(
      await screen.findByText(/Closing or reloading the tab loses them/i),
    ).toBeInTheDocument()

    const nameInput = screen.getByLabelText(/Save current text as/i)
    await user.clear(nameInput)
    await user.type(nameInput, 'my-orders-copy')
    await user.click(screen.getByRole('button', { name: /^Save$/i }))

    expect(await screen.findByText('my-orders-copy')).toBeInTheDocument()
    // Security invariant FR-47: NEVER write specification text to browser storage
    expect(window.localStorage.length).toBe(0)
    expect(window.sessionStorage.length).toBe(0)

    await user.click(screen.getByRole('button', { name: /Delete my-orders-copy/i }))
    expect(screen.queryByText('my-orders-copy')).not.toBeInTheDocument()
  })

  it('fetches installed features for the uses picker and inserts chosen feature at top (FR-21)', async () => {
    sessionStore.loadIntoEditor({
      text: 'specification S "S" {\n  topic "t"\n}\n',
      label: 'S',
    })

    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url
      if (url.includes('/language')) {
        return jsonResponse({
          features: [
            { feature: 'core', version: '1', kind: 'core', title: 'The core', document: '/language/core/1' },
            { feature: 'api', version: '1', kind: 'domain', title: 'HTTP APIs', document: '/language/api/1' },
            { feature: 'css', version: '1', kind: 'query-language', title: 'CSS selectors', document: '/language/css/1' },
          ],
        })
      }
      return jsonResponse({ valid: true, diagnostics: [] })
    })

    const user = userEvent.setup()
    renderEditor()

    await user.click(screen.getByRole('button', { name: /Uses picker/i }))
    const featureList = await screen.findByRole('list', { name: /Installed server features/i })
    expect(within(featureList).queryByText('core 1')).not.toBeInTheDocument()
    expect(within(featureList).getByText('api 1')).toBeInTheDocument()
    expect(within(featureList).getByText('css 1')).toBeInTheDocument()

    const addButtons = within(featureList).getAllByRole('button', { name: /Add to uses/i })
    await user.click(addButtons[0]!)
    expect(sessionStore.getEditorDraft().text).toContain('  uses api 1')
  })

  it('keeps Format absent by default and shows clean absent state on 404 when enabled (FR-23)', async () => {
    const sampleText = ACME_GALLERY.find((e) => e.id === 'acme-orders')!.text
    sessionStore.loadIntoEditor({ text: sampleText, label: 'acme-orders' })
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url
      if (url.includes('/specifications/format')) {
        return new Response('', { status: 404 })
      }
      return jsonResponse({ valid: true, diagnostics: [] })
    })

    const { unmount } = renderEditor()
    expect(screen.queryByRole('button', { name: /^Format$/i })).not.toBeInTheDocument()
    unmount()

    renderEditor({ showFormatButton: true })
    const formatBtn = screen.getByRole('button', { name: /^Format$/i })
    fireEvent.click(formatBtn)
    expect(
      await screen.findByText(/does not expose POST \/specifications\/format yet/i),
    ).toBeInTheDocument()
  })
})
