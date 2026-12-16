import { describe, expect, it, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'
import { MarkdownView } from './MarkdownView'
import { ProposalCards } from './ProposalCards'
import { aiStore } from './ai-store'
import { sessionStore } from '@/lib/session-store'

vi.mock('@tanstack/react-router', () => ({
  useNavigate: () => vi.fn(),
}))

describe('AI Assistant components', () => {
  beforeEach(() => {
    aiStore.resetAll()
    sessionStore.clearAll()
  })

  it('renders markdown strictly as plain React nodes without HTML execution (FR-47)', () => {
    const { container } = render(
      <MarkdownView
        content={`## Summary\n\nCheck \`uses api 1\` and **never** execute <script>alert(1)</script> or <img src=x onerror=alert(1)>.\n\n\`\`\`dc\nspecification Test "t" {}\n\`\`\``}
      />,
    )
    expect(container.querySelector('script')).toBeNull()
    expect(container.querySelector('img')).toBeNull()
    expect(screen.getByText(/<script>alert\(1\)<\/script>/)).toBeInTheDocument()
    expect(screen.getByText(/specification Test/)).toBeInTheDocument()
  })

  it('renders verified spec proposal with operator checklist and applies via registered undo-safe handler', () => {
    const appliedSpecs: string[] = []
    aiStore.registerApplyEditHandler((spec) => appliedSpecs.push(spec))

    render(
      <ProposalCards
        proposals={[
          {
            kind: 'spec_edit',
            payload: {
              specification: 'specification Acme "Collect" {\n  uses api 1, jq 1\n  topic "acme"\n}',
              title: 'Acme spec',
              summary: 'Collects Acme items.',
              valid: true,
              errorCount: 0,
              warningCount: 0,
              diagnostics: [],
              operatorRequirements: [
                {
                  kind: 'secret-origins',
                  name: 'acme-key',
                  propertyKey: 'data.collector.credentials.acme-key.origins',
                  suggestedValue: 'https://api.example.com',
                  configured: false,
                },
              ],
              notes: ['Start with limit=10.'],
            },
          },
        ]}
      />,
    )

    expect(screen.getByText('Valid · 0 errors')).toBeInTheDocument()
    expect(screen.getByText('data.collector.credentials.acme-key.origins=https://api.example.com')).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: /Apply to editor/i }))
    expect(appliedSpecs).toHaveLength(1)
    expect(appliedSpecs[0]).toContain('specification Acme')
  })
})
