import * as React from 'react'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import { IntegrityCheckPanel } from './IntegrityCheckPanel'
import { RecoveryPanel } from './RecoveryPanel'

/** Maintenance of topics: the check for a position written twice, and the recovery of a topic into a clean one. */
export function MaintenancePage() {
  const [activeTab, setActiveTab] = React.useState<'integrity' | 'recovery'>('integrity')
  const [selectedTopic, setSelectedTopic] = React.useState<string | null>(null)

  return (
    <div className="space-y-6">
      <div>
        <div className="eyebrow">Server</div>
        <h1 className="mt-1 text-2xl font-semibold tracking-tight">Topic maintenance</h1>
        <p className="mt-1.5 max-w-[65ch] text-ink-muted">
          Check a topic for a position written twice, and recover it into a clean topic.
        </p>
      </div>

      <Tabs
        value={activeTab}
        onValueChange={(value) => {
          if (value === 'integrity' || value === 'recovery') setActiveTab(value)
        }}
      >
        <TabsList aria-label="Topic operations">
          <TabsTrigger value="integrity">Integrity checks</TabsTrigger>
          <TabsTrigger value="recovery">Recovery</TabsTrigger>
        </TabsList>

        <TabsContent value="integrity">
          <IntegrityCheckPanel
            selectedTopic={selectedTopic}
            onSelectTopic={setSelectedTopic}
            onOpenRecovery={(topic) => {
              setSelectedTopic(topic)
              setActiveTab('recovery')
            }}
          />
        </TabsContent>

        <TabsContent value="recovery">
          <RecoveryPanel
            selectedTopic={selectedTopic}
            onSelectTopic={setSelectedTopic}
            onOpenIntegrityChecks={(topic) => {
              setSelectedTopic(topic)
              setActiveTab('integrity')
            }}
          />
        </TabsContent>
      </Tabs>
    </div>
  )
}
