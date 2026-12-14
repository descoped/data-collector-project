import { StatePanel } from '@/components/shared/StatePanel'

export function DemoPage() {
  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-bold tracking-tight">Acme demo</h1>
      <StatePanel
        variant="empty"
        title="Ten-step Acme walkthrough"
        description="Guided tour of dc using the bundled Acme stand-in specifications."
      />
    </div>
  )
}
