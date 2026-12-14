import { StatePanel } from '@/components/shared/StatePanel'

export function HostsPage() {
  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-bold tracking-tight">Hosts</h1>
      <StatePanel
        variant="empty"
        title="Host limiter"
        description="View per-host caps, spacing, pauses, blocks, and budgets."
      />
    </div>
  )
}
