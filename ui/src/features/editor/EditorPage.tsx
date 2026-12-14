import { StatePanel } from '@/components/shared/StatePanel'

export function EditorPage() {
  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-bold tracking-tight">Specification editor</h1>
      <StatePanel
        variant="empty"
        title="Editor workspace"
        description="Paste or pick an Acme specification to validate, dry-run, or start a task."
      />
    </div>
  )
}
