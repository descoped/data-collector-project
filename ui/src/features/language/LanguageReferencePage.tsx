import * as React from 'react'
import { useQueries, useQuery } from '@tanstack/react-query'
import { useNavigate } from '@tanstack/react-router'
import { BookOpen, Search } from 'lucide-react'
import { languageFeatureQueryOptions, languageListQueryOptions } from '@/api/queries'
import {
  DcApiError,
  type LanguageFeatureSummary,
  type LanguageNotFoundPayload,
} from '@/api/types'
import { StatePanel } from '@/components/shared/StatePanel'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { insertOrUpdateUses, insertWordSnippet } from '@/features/editor/uses-helper'
import { cn } from '@/lib/cn'
import { sessionStore } from '@/lib/session-store'
import { FeatureDetail } from './FeatureDetail'

export interface LanguageSearchParams {
  feature?: string
  version?: string
  code?: string
}

export function LanguageReferencePage({ search }: { search?: LanguageSearchParams }) {
  const navigate = useNavigate()
  const [filter, setFilter] = React.useState('')
  const [manualSelection, setManualSelection] = React.useState<{
    feature: string
    version: string
  } | null>(null)

  const listQuery = useQuery(languageListQueryOptions())
  const features = listQuery.data?.features ?? []

  const searchCode = search?.code
  const searchFeature = search?.feature
  const searchVersion = search?.version

  // FR-19: When ?code=<codeName> is provided, fetch installed feature docs to find its owner.
  const codeLookupQueries = useQueries({
    queries: searchCode
      ? features.map((f) => ({
          ...languageFeatureQueryOptions(f.feature, f.version),
          enabled: Boolean(searchCode),
        }))
      : [],
  })

  let matchedFeatureForCode: { feature: string; version: string } | null = null
  if (searchCode) {
    for (const q of codeLookupQueries) {
      const doc = q.data
      if (doc && Array.isArray(doc.codes) && doc.codes.some((c) => c.code === searchCode)) {
        matchedFeatureForCode = { feature: doc.feature, version: doc.version }
        break
      }
    }
  }

  const codeLookupDone =
    Boolean(searchCode) &&
    features.length > 0 &&
    codeLookupQueries.every((q) => !q.isLoading)

  // Derive active feature purely during render (zero effect-driven setState).
  const activeSelection: { feature: string; version: string } | null =
    searchFeature && searchVersion
      ? { feature: searchFeature, version: searchVersion }
      : searchCode && matchedFeatureForCode
        ? matchedFeatureForCode
        : manualSelection
          ? manualSelection
          : features.length > 0 && (!searchCode || codeLookupDone)
            ? { feature: features[0]!.feature, version: features[0]!.version }
            : null

  const activeFeature = activeSelection?.feature ?? ''
  const activeVersion = activeSelection?.version ?? ''

  const detailQuery = useQuery({
    ...languageFeatureQueryOptions(activeFeature, activeVersion),
    enabled: Boolean(activeFeature && activeVersion),
  })

  const q = filter.trim().toLowerCase()
  const filteredFeatures = q
    ? features.filter(
        (item) =>
          item.feature.toLowerCase().includes(q) ||
          item.title.toLowerCase().includes(q) ||
          item.kind.toLowerCase().includes(q),
      )
    : features

  const handleSelectFeature = (item: Pick<LanguageFeatureSummary, 'feature' | 'version'>) => {
    setManualSelection({ feature: item.feature, version: item.version })
    void navigate({
      to: '/language',
      search: {
        feature: item.feature,
        version: item.version,
      },
    })
  }

  const handleAddToUses = (feature: string, version: string) => {
    const current = sessionStore.getEditorDraft()
    const nextText = insertOrUpdateUses(current.text, feature, version)
    sessionStore.setEditorDraft({ text: nextText })
    void navigate({ to: '/editor' })
  }

  const handleInsertWord = (feature: string, version: string, word: string) => {
    const current = sessionStore.getEditorDraft()
    const withUses = feature !== 'core' ? insertOrUpdateUses(current.text, feature, version) : current.text
    const nextText = insertWordSnippet(withUses, word)
    sessionStore.setEditorDraft({ text: nextText })
    void navigate({ to: '/editor' })
  }

  const handleSelectCode = (code: string) => {
    setManualSelection(null)
    void navigate({
      to: '/language',
      search: { code },
    })
  }

  // Extract fallback features from 404 response payload (FR-20)
  const notFoundError =
    detailQuery.error instanceof DcApiError && detailQuery.error.kind === 'not-found'
      ? detailQuery.error
      : null
  const notFoundPayload = notFoundError?.data as LanguageNotFoundPayload | null | undefined
  const notFoundFeatures: LanguageFeatureSummary[] =
    Array.isArray(notFoundPayload?.features) && notFoundPayload.features.length > 0
      ? notFoundPayload.features
      : features

  return (
    <div className="space-y-4 min-w-0">
      <div className="space-y-1">
        <h1 className="text-2xl font-bold tracking-tight">Language reference</h1>
        <p className="text-sm text-muted-foreground">
          Features, blocks, words, and diagnostic codes installed on this dc server.
        </p>
      </div>

      {searchCode && codeLookupDone && !matchedFeatureForCode ? (
        <div
          role="status"
          className="rounded-md border border-amber-700/40 bg-amber-50 p-3 text-sm text-amber-950 dark:border-amber-400/40 dark:bg-amber-950/40 dark:text-amber-100"
        >
          Diagnostic code <code className="font-mono font-semibold">{searchCode}</code> was not found in the features installed on this server.
        </div>
      ) : null}

      {listQuery.isLoading ? (
        <StatePanel
          variant="loading"
          title="Loading language features"
          description="Reading installed features from GET /language."
        />
      ) : listQuery.isError ? (
        <StatePanel
          variant="error"
          title="Could not load language reference"
          description={
            listQuery.error instanceof DcApiError
              ? listQuery.error.message
              : 'Server not reachable. Check that dc is running and try again.'
          }
          action={
            <Button type="button" variant="outline" size="sm" onClick={() => void listQuery.refetch()}>
              Retry
            </Button>
          }
        />
      ) : features.length === 0 ? (
        <StatePanel
          variant="empty"
          title="No language features listed"
          description="This server returned an empty feature list from GET /language."
        />
      ) : (
        <div className="grid min-w-0 grid-cols-1 gap-4 lg:grid-cols-[17rem_minmax(0,1fr)]">
          {/* Feature sidebar list */}
          <aside aria-label="Installed features" className="min-w-0 space-y-3">
            <div className="space-y-1">
              <Label htmlFor="language-feature-filter" className="sr-only">
                Filter features
              </Label>
              <div className="relative">
                <Search
                  className="pointer-events-none absolute left-2.5 top-2.5 h-4 w-4 text-muted-foreground"
                  aria-hidden="true"
                />
                <Input
                  id="language-feature-filter"
                  value={filter}
                  onChange={(event) => setFilter(event.target.value)}
                  placeholder="Filter features..."
                  className="pl-8"
                />
              </div>
            </div>

            <ul className="space-y-1.5" aria-label="Language features">
              {filteredFeatures.map((item) => {
                const isSelected =
                  item.feature === activeFeature && item.version === activeVersion
                return (
                  <li key={`${item.feature}@${item.version}`}>
                    <button
                      type="button"
                      onClick={() => handleSelectFeature(item)}
                      aria-current={isSelected ? 'true' : undefined}
                      className={cn(
                        'w-full cursor-pointer rounded-md border px-3 py-2 text-left transition-colors focus-visible:outline-2 focus-visible:outline-ring',
                        isSelected
                          ? 'border-primary bg-primary text-primary-foreground'
                          : 'border-border bg-card text-card-foreground hover:bg-muted',
                      )}
                    >
                      <div className="flex items-center justify-between gap-2">
                        <span className="font-mono text-sm font-semibold">
                          {item.feature} {item.version}
                        </span>
                        <Badge
                          variant={isSelected ? 'secondary' : 'outline'}
                          className="text-[11px]"
                        >
                          {item.kind}
                        </Badge>
                      </div>
                      <p
                        className={cn(
                          'mt-0.5 truncate text-xs',
                          isSelected ? 'text-primary-foreground/90' : 'text-muted-foreground',
                        )}
                      >
                        {item.title}
                      </p>
                    </button>
                  </li>
                )
              })}
            </ul>
          </aside>

          {/* Feature detail area */}
          <section aria-label="Feature documentation" className="min-w-0">
            {searchCode && !matchedFeatureForCode && !codeLookupDone ? (
              <StatePanel
                variant="loading"
                title={`Looking up ${searchCode}`}
                description="Searching installed language features for that diagnostic code."
              />
            ) : !activeFeature || !activeVersion ? (
              <StatePanel
                variant="empty"
                title="Choose a feature"
                description="Pick a feature from the list to inspect its blocks, words, and diagnostic codes."
              />
            ) : detailQuery.isLoading ? (
              <StatePanel
                variant="loading"
                title={`Loading ${activeFeature} ${activeVersion}`}
                description="Reading the feature document from the server."
              />
            ) : notFoundError ? (
              <div className="space-y-4">
                <StatePanel
                  variant="error"
                  title={`Feature ${activeFeature} ${activeVersion} was not found`}
                  description={notFoundError.serverMessage ?? notFoundError.message}
                />
                {notFoundFeatures.length > 0 ? (
                  <div className="space-y-2 rounded-lg border border-border bg-card p-4">
                    <div className="flex items-center gap-2 text-sm font-semibold">
                      <BookOpen className="h-4 w-4 shrink-0 text-primary" aria-hidden="true" />
                      <h2>Available features on this server</h2>
                    </div>
                    <ul className="grid grid-cols-1 gap-2 sm:grid-cols-2">
                      {notFoundFeatures.map((item) => (
                        <li key={`${item.feature}@${item.version}`}>
                          <Button
                            type="button"
                            variant="outline"
                            className="h-auto w-full justify-between py-2 text-left"
                            onClick={() => handleSelectFeature(item)}
                          >
                            <span className="font-mono text-xs font-semibold">
                              {item.feature} {item.version}
                            </span>
                            <span className="truncate text-xs text-muted-foreground">
                              {item.title}
                            </span>
                          </Button>
                        </li>
                      ))}
                    </ul>
                  </div>
                ) : null}
              </div>
            ) : detailQuery.isError ? (
              <StatePanel
                variant="error"
                title={`Could not load ${activeFeature} ${activeVersion}`}
                description={
                  detailQuery.error instanceof DcApiError
                    ? detailQuery.error.message
                    : 'Check that dc is reachable and try again.'
                }
                action={
                  <Button type="button" variant="outline" size="sm" onClick={() => void detailQuery.refetch()}>
                    Retry
                  </Button>
                }
              />
            ) : detailQuery.data ? (
              <FeatureDetail
                document={detailQuery.data}
                highlightedCode={searchCode}
                onAddToUses={handleAddToUses}
                onInsertWord={handleInsertWord}
                onSelectCode={handleSelectCode}
              />
            ) : null}
          </section>
        </div>
      )}
    </div>
  )
}
