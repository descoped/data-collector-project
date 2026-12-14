import { StatePanel } from '@/components/shared/StatePanel'

export function DraftPage() {
  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-bold tracking-tight">Draft specification</h1>
      <StatePanel
        variant="empty"
        title="Draft from OpenAPI or OData"
        description="Upload an OpenAPI or OData document to draft a specification."
      />
    </div>
  )
}
