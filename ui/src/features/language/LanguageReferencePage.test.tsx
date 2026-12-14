import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createQueryClient } from '@/api/queries'
import { tokenStore } from '@/auth/token-store'
import { sessionStore } from '@/lib/session-store'
import { LanguageReferencePage, type LanguageSearchParams } from './LanguageReferencePage'

const mockNavigate = vi.fn()

vi.mock('@tanstack/react-router', () => ({
  useNavigate: () => mockNavigate,
}))

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

const FEATURES_LIST = {
  features: [
    { feature: 'core', version: '1', kind: 'core', title: 'The core', document: '/language/core/1' },
    { feature: 'api', version: '1', kind: 'domain', title: 'HTTP APIs', document: '/language/api/1' },
  ],
}

const CORE_DOC = {
  feature: 'core',
  version: '1',
  kind: 'core',
  title: 'The core',
  meaning: 'What every specification shares.',
  blocks: [{ name: 'specification', noun: 'the specification', meaning: 'Top block', sections: ['uses', 'headers'], atLeastOne: 'function', entry: [] }],
  slots: [{ kind: 'name', meaning: 'An identifier.' }],
  words: [
    {
      word: 'uses',
      in: 'specification',
      group: 'uses',
      order: 0,
      follows: [{ slot: 'name', role: 'feature' }],
      required: true,
      repeats: false,
      excludes: [],
      default: null,
      meaning: 'Features the text uses.',
      codes: ['spec.not-in-uses'],
    },
  ],
  reserved: ['if', 'else'],
  codes: [
    { code: 'spec.not-in-uses', meaning: 'The word belongs to a feature not listed on the uses line.' },
  ],
}

const API_DOC = {
  feature: 'api',
  version: '1',
  kind: 'domain',
  title: 'HTTP APIs',
  meaning: 'Collect HTTP APIs and feeds.',
  blocks: [],
  slots: [],
  words: [
    {
      word: 'source',
      in: 'specification',
      group: 'header',
      order: 1,
      follows: [{ slot: 'string', role: 'base URL' }],
      required: false,
      repeats: false,
      excludes: [],
      default: null,
      meaning: 'The source base URL.',
      codes: [],
    },
  ],
  reserved: [],
  codes: [{ code: 'check.unknown-source', meaning: 'Source is missing.' }],
}

function renderLanguage(search?: LanguageSearchParams) {
  const client = createQueryClient()
  return render(
    <QueryClientProvider client={client}>
      <LanguageReferencePage search={search} />
    </QueryClientProvider>,
  )
}

describe('LanguageReferencePage (FR-19, FR-20, FR-21)', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    mockNavigate.mockReset()
    sessionStore.clearAll()
    tokenStore.resetForTests('http://127.0.0.1:9995')
    tokenStore.setCredentials('http://127.0.0.1:9995', 'test-token', false)
  })

  it('deep-links ?code=spec.not-in-uses to the owning feature and highlights the matching code (FR-19)', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url
      if (url.endsWith('/language')) return jsonResponse(FEATURES_LIST)
      if (url.endsWith('/language/core/1')) return jsonResponse(CORE_DOC)
      if (url.endsWith('/language/api/1')) return jsonResponse(API_DOC)
      return jsonResponse({ message: 'Not found', features: FEATURES_LIST.features }, 404)
    })

    renderLanguage({ code: 'spec.not-in-uses' })

    expect(await screen.findByText('Linked code')).toBeInTheDocument()
    const highlighted = document.getElementById('code-spec.not-in-uses')
    expect(highlighted).toHaveAttribute('data-highlighted', 'true')
    expect(highlighted).toHaveTextContent('not listed on the uses line')
  })

  it('handles 404 missing version by showing server message and available features list (FR-20)', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url
      if (url.endsWith('/language')) return jsonResponse(FEATURES_LIST)
      if (url.endsWith('/language/api/99')) {
        return jsonResponse(
          {
            message: 'Feature api version 99 is not installed on this server.',
            features: FEATURES_LIST.features,
          },
          404,
        )
      }
      if (url.endsWith('/language/api/1')) return jsonResponse(API_DOC)
      return jsonResponse(CORE_DOC)
    })

    renderLanguage({ feature: 'api', version: '99' })

    expect(
      await screen.findByText('Feature api version 99 is not installed on this server.'),
    ).toBeInTheDocument()
    expect(screen.getByText('Available features on this server')).toBeInTheDocument()
  })

  it('adds a feature to uses in sessionStore and navigates to /editor (FR-21)', async () => {
    sessionStore.loadIntoEditor({
      text: 'specification S "S" {\n  topic "t"\n}\n',
      label: 'S',
    })

    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url
      if (url.endsWith('/language')) return jsonResponse(FEATURES_LIST)
      if (url.endsWith('/language/api/1')) return jsonResponse(API_DOC)
      return jsonResponse(CORE_DOC)
    })

    const user = userEvent.setup()
    renderLanguage({ feature: 'api', version: '1' })

    const addBtn = await screen.findByRole('button', { name: /Add to uses/i })
    await user.click(addBtn)

    await waitFor(() => {
      expect(sessionStore.getEditorDraft().text).toContain('  uses api 1')
    })
    expect(mockNavigate).toHaveBeenCalledWith({ to: '/editor' })
  })
})
