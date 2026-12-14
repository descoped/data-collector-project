import { StatePanel } from '@/components/shared/StatePanel'

export function TopicsPage() {
  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-bold tracking-tight">Topics</h1>
      <StatePanel
        variant="empty"
        title="Topic integrity and recovery"
        description="Check topics for duplicate positions, run recovery, and inspect collected content."
      />
    </div>
  )
}
