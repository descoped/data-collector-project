import * as React from 'react'
import { ArrowRight, Code2, Plus } from 'lucide-react'
import type { LanguageFeatureDocument } from '@/api/types'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'

export interface FeatureDetailProps {
  document: LanguageFeatureDocument
  highlightedCode?: string
  onAddToUses: (feature: string, version: string) => void
  onInsertWord: (feature: string, version: string, snippet: string) => void
  onSelectCode?: (code: string) => void
}

type SchemaPart =
  | { keyword: string }
  | { sign: string }
  | { slot: string; role?: string; name?: string }
  | { option: SchemaPart[] }
  | { choice: SchemaPart[][] }
  | { repeat: SchemaPart[]; separator?: string }
  | { opens: string }

function formatPart(part: unknown): string {
  if (!part || typeof part !== 'object') return ''
  const p = part as Partial<SchemaPart> & Record<string, unknown>
  if (typeof p.keyword === 'string') return p.keyword
  if (typeof p.sign === 'string') return p.sign
  if (typeof p.slot === 'string') return `<${p.name || p.slot}>`
  if (typeof p.opens === 'string') return `{ /* ${p.opens} */ }`
  if (Array.isArray(p.option)) return `[${formatParts(p.option)}]`
  if (Array.isArray(p.choice)) {
    return `(${p.choice.map((branch) => formatParts(branch)).join(' | ')})`
  }
  if (Array.isArray(p.repeat)) {
    const sep = typeof p.separator === 'string' ? p.separator : ','
    return `${formatParts(p.repeat)}${sep} ...`
  }
  return ''
}

function formatParts(parts: unknown): string {
  if (!Array.isArray(parts)) return ''
  return parts
    .map((part) => formatPart(part))
    .filter(Boolean)
    .join(' ')
}

function normalizeSlots(
  slots: LanguageFeatureDocument['slots'],
): Array<{ kind: string; meaning: string }> {
  if (!slots) return []
  if (Array.isArray(slots)) {
    return slots.map((entry) => ({
      kind: String(entry.kind ?? entry.name ?? ''),
      meaning: String(entry.meaning ?? ''),
    }))
  }
  return Object.entries(slots).map(([kind, meaning]) => ({
    kind,
    meaning: typeof meaning === 'string' ? meaning : JSON.stringify(meaning),
  }))
}

function normalizeBuildsOn(buildsOn: LanguageFeatureDocument['buildsOn']): string[] {
  if (!Array.isArray(buildsOn)) return []
  return buildsOn
    .map((item) => {
      if (typeof item === 'string') return item
      if (item && typeof item === 'object' && 'feature' in item) {
        return item.version ? `${item.feature} ${item.version}` : item.feature
      }
      return ''
    })
    .filter(Boolean)
}

export function FeatureDetail({
  document: doc,
  highlightedCode,
  onAddToUses,
  onInsertWord,
  onSelectCode,
}: FeatureDetailProps) {
  const codeRowRefs = React.useRef<Record<string, HTMLLIElement | null>>({})

  React.useEffect(() => {
    if (!highlightedCode) return
    const target = codeRowRefs.current[highlightedCode]
    if (target) {
      target.scrollIntoView({ behavior: 'smooth', block: 'center' })
    }
  }, [highlightedCode, doc.feature, doc.version])

  const buildsOn = normalizeBuildsOn(doc.buildsOn)
  const blocks = Array.isArray(doc.blocks) ? doc.blocks : []
  const slots = normalizeSlots(doc.slots)
  const words = Array.isArray(doc.words) ? doc.words : []
  const takes = Array.isArray(doc.takes) ? doc.takes : []
  const reserved = Array.isArray(doc.reserved) ? doc.reserved : []
  const codes = Array.isArray(doc.codes) ? doc.codes : []
  const queriesDoc =
    doc.queries && !Array.isArray(doc.queries) && typeof doc.queries === 'object'
      ? (doc.queries as Record<string, unknown>)
      : null
  const functionsList = Array.isArray(doc.functions) ? doc.functions : []
  const signersList = Array.isArray(doc.signers) ? doc.signers : []
  const optionsList = Array.isArray(doc.options) ? doc.options : []

  return (
    <div className="space-y-4 min-w-0">
      {/* Feature header */}
      <Card>
        <CardHeader className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
          <div className="min-w-0 space-y-1.5">
            <div className="flex flex-wrap items-center gap-2">
              <CardTitle className="text-xl">{doc.title}</CardTitle>
              <Badge variant="info" className="font-mono">
                {doc.feature} {doc.version}
              </Badge>
              <Badge variant="secondary">{doc.kind}</Badge>
            </div>
            {doc.meaning ? <CardDescription className="text-sm text-foreground">{doc.meaning}</CardDescription> : null}
            {buildsOn.length > 0 ? (
              <p className="text-xs text-muted-foreground">
                Builds on:{' '}
                <span className="font-mono text-foreground">{buildsOn.join(', ')}</span>
              </p>
            ) : null}
          </div>

          {doc.feature !== 'core' ? (
            <Button
              type="button"
              size="sm"
              className="shrink-0 self-start"
              onClick={() => onAddToUses(doc.feature, doc.version)}
            >
              <Plus className="h-4 w-4" aria-hidden="true" />
              <span>Add to uses</span>
            </Button>
          ) : null}
        </CardHeader>
      </Card>

      {/* Query language capability summary */}
      {queriesDoc ? (
        <Card>
          <CardHeader>
            <CardTitle className="text-base">Queries</CardTitle>
          </CardHeader>
          <CardContent className="space-y-2 text-sm">
            {typeof queriesDoc.gives === 'string' ? <p>{queriesDoc.gives}</p> : null}
            <div className="flex flex-wrap gap-2 text-xs">
              <Badge variant={queriesDoc.splits ? 'success' : 'secondary'}>
                {queriesDoc.splits ? 'Splits items' : 'Value only'}
              </Badge>
              <Badge variant={queriesDoc.takesBindings ? 'info' : 'secondary'}>
                {queriesDoc.takesBindings ? 'Takes bindings' : 'No bindings'}
              </Badge>
              {queriesDoc.readsInput ? <Badge variant="outline">Reads pipeline input</Badge> : null}
            </div>
          </CardContent>
        </Card>
      ) : null}

      {/* Blocks */}
      {blocks.length > 0 ? (
        <Card>
          <CardHeader>
            <CardTitle className="text-base">Blocks ({blocks.length})</CardTitle>
          </CardHeader>
          <CardContent className="space-y-3">
            {blocks.map((block, idx) => {
              const name = String(block.name ?? block.block ?? `block-${idx}`)
              const sections = Array.isArray(block.sections) ? block.sections : []
              return (
                <div key={`${name}-${idx}`} className="space-y-1 rounded-md border border-border p-3 text-sm">
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="font-mono font-semibold">{name}</span>
                    {typeof block.noun === 'string' ? (
                      <span className="text-xs text-muted-foreground">({block.noun})</span>
                    ) : null}
                    {typeof block.atLeastOne === 'string' && block.atLeastOne ? (
                      <Badge variant="outline" className="text-xs">
                        at least one: {block.atLeastOne}
                      </Badge>
                    ) : null}
                  </div>
                  {block.meaning ? <p className="text-muted-foreground">{block.meaning}</p> : null}
                  {sections.length > 0 ? (
                    <p className="text-xs text-muted-foreground">
                      Sections: <span className="text-foreground">{sections.map(String).join(' -> ')}</span>
                    </p>
                  ) : null}
                </div>
              )
            })}
          </CardContent>
        </Card>
      ) : null}

      {/* Words */}
      {words.length > 0 ? (
        <Card>
          <CardHeader>
            <CardTitle className="text-base">Words ({words.length})</CardTitle>
          </CardHeader>
          <CardContent className="space-y-3">
            {words.map((word, idx) => {
              const syntax =
                typeof word.syntax === 'string'
                  ? word.syntax
                  : formatParts(word.follows)
              const fullSyntax = syntax ? `${word.word} ${syntax}` : word.word
              const blockIn = typeof word.in === 'string' ? word.in : word.slot
              const wordCodes = Array.isArray(word.codes) ? word.codes : []

              return (
                <div
                  key={`${word.word}-${blockIn ?? idx}-${idx}`}
                  className="space-y-2 rounded-md border border-border p-3 text-sm"
                >
                  <div className="flex flex-col gap-2 sm:flex-row sm:items-start sm:justify-between">
                    <div className="min-w-0 space-y-1">
                      <div className="flex flex-wrap items-center gap-2">
                        <code className="rounded bg-muted px-1.5 py-0.5 font-mono text-xs font-semibold">
                          {fullSyntax}
                        </code>
                        {blockIn ? (
                          <Badge variant="secondary" className="font-mono text-xs">
                            in {blockIn}
                          </Badge>
                        ) : null}
                        {word.required === true ? <Badge variant="info">required</Badge> : null}
                        {word.repeats === true ? <Badge variant="outline">repeats</Badge> : null}
                      </div>
                      {word.meaning ? <p className="text-muted-foreground">{word.meaning}</p> : null}
                      {typeof word.default === 'string' && word.default ? (
                        <p className="text-xs text-muted-foreground">
                          Default: <span className="font-mono text-foreground">{word.default}</span>
                        </p>
                      ) : null}
                    </div>

                    <Button
                      type="button"
                      variant="outline"
                      size="sm"
                      className="shrink-0 self-start"
                      onClick={() => onInsertWord(doc.feature, doc.version, word.word)}
                    >
                      <Code2 className="h-3.5 w-3.5" aria-hidden="true" />
                      <span>Insert in editor</span>
                    </Button>
                  </div>

                  {wordCodes.length > 0 ? (
                    <div className="flex flex-wrap items-center gap-1.5 text-xs">
                      <span className="text-muted-foreground">Codes:</span>
                      {wordCodes.map((code) => (
                        <button
                          key={code}
                          type="button"
                          onClick={() => onSelectCode?.(code)}
                          className="rounded bg-muted px-1.5 py-0.5 font-mono text-primary hover:underline cursor-pointer"
                        >
                          {code}
                        </button>
                      ))}
                    </div>
                  ) : null}
                </div>
              )
            })}
          </CardContent>
        </Card>
      ) : null}

      {/* Taken words */}
      {takes.length > 0 ? (
        <Card>
          <CardHeader>
            <CardTitle className="text-base">Taken words ({takes.length})</CardTitle>
            <CardDescription>
              Words owned by another feature that this feature&apos;s blocks accept.
            </CardDescription>
          </CardHeader>
          <CardContent className="space-y-2">
            {takes.map((taken, idx) => {
              const word = String(taken.word ?? '')
              const owner = String(taken.owner ?? '')
              const blockIn = String(taken.in ?? '')
              const syntax = formatParts(taken.follows)
              return (
                <div key={`${owner}-${word}-${idx}`} className="space-y-1 rounded-md border border-border p-3 text-sm">
                  <div className="flex flex-wrap items-center gap-2">
                    <code className="rounded bg-muted px-1.5 py-0.5 font-mono text-xs font-semibold">
                      {syntax ? `${word} ${syntax}` : word}
                    </code>
                    {owner ? <Badge variant="info">owner: {owner}</Badge> : null}
                    {blockIn ? <Badge variant="secondary">in {blockIn}</Badge> : null}
                  </div>
                  {typeof taken.meaning === 'string' ? (
                    <p className="text-muted-foreground">{taken.meaning}</p>
                  ) : null}
                </div>
              )
            })}
          </CardContent>
        </Card>
      ) : null}

      {/* Slots */}
      {slots.length > 0 ? (
        <Card>
          <CardHeader>
            <CardTitle className="text-base">Slots ({slots.length})</CardTitle>
          </CardHeader>
          <CardContent>
            <dl className="divide-y divide-border text-sm">
              {slots.map((slot) => (
                <div key={slot.kind} className="grid grid-cols-1 gap-1 py-2 sm:grid-cols-[10rem_1fr]">
                  <dt className="font-mono font-semibold">{slot.kind}</dt>
                  <dd className="text-muted-foreground">{slot.meaning}</dd>
                </div>
              ))}
            </dl>
          </CardContent>
        </Card>
      ) : null}

      {/* Provider-specific sections: functions, signers, fetcher options */}
      {functionsList.length > 0 ? (
        <Card>
          <CardHeader>
            <CardTitle className="text-base">Functions ({functionsList.length})</CardTitle>
          </CardHeader>
          <CardContent className="space-y-2 text-sm">
            {functionsList.map((fn, idx) => (
              <div key={`${String(fn.name ?? idx)}-${idx}`} className="space-y-1 rounded-md border border-border p-3">
                <p className="font-mono font-semibold">{String(fn.name ?? '')}</p>
                {typeof fn.meaning === 'string' ? <p className="text-muted-foreground">{fn.meaning}</p> : null}
                {typeof fn.gives === 'string' ? (
                  <p className="text-xs text-muted-foreground">Gives: {fn.gives}</p>
                ) : null}
              </div>
            ))}
          </CardContent>
        </Card>
      ) : null}

      {signersList.length > 0 ? (
        <Card>
          <CardHeader>
            <CardTitle className="text-base">Signers ({signersList.length})</CardTitle>
          </CardHeader>
          <CardContent className="space-y-2 text-sm">
            {signersList.map((signer, idx) => (
              <div key={`${String(signer.name ?? idx)}-${idx}`} className="space-y-1 rounded-md border border-border p-3">
                <p className="font-mono font-semibold">{String(signer.name ?? '')}</p>
                {typeof signer.meaning === 'string' ? <p className="text-muted-foreground">{signer.meaning}</p> : null}
              </div>
            ))}
          </CardContent>
        </Card>
      ) : null}

      {optionsList.length > 0 ? (
        <Card>
          <CardHeader>
            <CardTitle className="text-base">Fetcher options ({optionsList.length})</CardTitle>
          </CardHeader>
          <CardContent className="space-y-2 text-sm">
            {optionsList.map((opt, idx) => (
              <div key={`${String(opt.name ?? idx)}-${idx}`} className="space-y-1 rounded-md border border-border p-3">
                <div className="flex flex-wrap items-center gap-2">
                  <span className="font-mono font-semibold">{String(opt.name ?? '')}</span>
                  {typeof opt.type === 'string' ? <Badge variant="secondary">{opt.type}</Badge> : null}
                  {opt.required === true ? <Badge variant="info">required</Badge> : null}
                </div>
                {typeof opt.meaning === 'string' ? <p className="text-muted-foreground">{opt.meaning}</p> : null}
              </div>
            ))}
          </CardContent>
        </Card>
      ) : null}

      {/* Reserved words */}
      {reserved.length > 0 ? (
        <Card>
          <CardHeader>
            <CardTitle className="text-base">Reserved words</CardTitle>
          </CardHeader>
          <CardContent className="flex flex-wrap gap-1.5">
            {reserved.map((word) => (
              <Badge key={word} variant="outline" className="font-mono">
                {word}
              </Badge>
            ))}
          </CardContent>
        </Card>
      ) : null}

      {/* Diagnostic codes (FR-19) */}
      <Card>
        <CardHeader>
          <CardTitle className="text-base">Diagnostic codes ({codes.length})</CardTitle>
        </CardHeader>
        <CardContent>
          {codes.length === 0 ? (
            <p className="text-sm text-muted-foreground">This feature declares no diagnostic codes.</p>
          ) : (
            <ul className="space-y-2" aria-label="Feature diagnostic codes">
              {codes.map((entry) => {
                const isHighlighted = highlightedCode === entry.code
                return (
                  <li
                    key={entry.code}
                    id={`code-${entry.code}`}
                    ref={(el) => {
                      codeRowRefs.current[entry.code] = el
                    }}
                    data-highlighted={isHighlighted ? 'true' : undefined}
                    className={
                      isHighlighted
                        ? 'space-y-1 rounded-md border-2 border-primary bg-accent/50 p-3 text-sm'
                        : 'space-y-1 rounded-md border border-border p-3 text-sm'
                    }
                  >
                    <div className="flex flex-wrap items-center gap-2">
                      <code className="font-mono text-xs font-semibold text-foreground">{entry.code}</code>
                      {entry.severity ? <Badge variant="secondary">{entry.severity}</Badge> : null}
                      {isHighlighted ? (
                        <Badge variant="info" className="gap-1">
                          <ArrowRight className="h-3 w-3" aria-hidden="true" />
                          <span>Linked code</span>
                        </Badge>
                      ) : null}
                    </div>
                    {entry.meaning ? <p className="text-muted-foreground">{entry.meaning}</p> : null}
                  </li>
                )
              })}
            </ul>
          )}
        </CardContent>
      </Card>
    </div>
  )
}
