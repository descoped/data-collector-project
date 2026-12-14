import { StatePanel } from '@/components/shared/StatePanel'

export interface LanguageSearchParams {
  feature?: string
  version?: string
  code?: string
}

export function LanguageReferencePage({ search }: { search?: LanguageSearchParams }) {
  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-bold tracking-tight">Language reference</h1>
      <StatePanel
        variant="empty"
        title="Specification language"
        description={
          search?.code
            ? `Looking up diagnostic code ${search.code}.`
            : 'Browse features, blocks, words, and diagnostic codes loaded by this server.'
        }
      />
    </div>
  )
}
