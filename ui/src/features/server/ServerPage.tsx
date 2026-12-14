import { StatePanel } from '@/components/shared/StatePanel'

export function ServerPage() {
  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-bold tracking-tight">Server</h1>
      <StatePanel
        variant="empty"
        title="Server health and modules"
        description="Inspect host-state store, loaded modules, configuration keys, and credential bindings."
      />
    </div>
  )
}
