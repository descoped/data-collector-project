import { StatePanel } from '@/components/shared/StatePanel'

export function MetricsPage() {
  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-bold tracking-tight">Metrics</h1>
      <StatePanel
        variant="empty"
        title="No data yet. Start a task."
        description="Live Prometheus metrics charts for tasks, requests, content stream, and host limiter."
      />
    </div>
  )
}
