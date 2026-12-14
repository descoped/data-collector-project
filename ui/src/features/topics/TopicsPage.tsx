import * as React from 'react'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import { IntegrityCheckPanel } from './IntegrityCheckPanel'
import { RecoveryPanel } from './RecoveryPanel'
import { TopicContentPanel } from './TopicContentPanel'

export function TopicsPage() {
  const [activeTab, setActiveTab] = React.useState<'integrity' | 'recovery' | 'content'>('integrity')
  const [selectedTopic, setSelectedTopic] = React.useState<string | null>(null)

  const handleOpenRecovery = (topic: string) => {
    setSelectedTopic(topic)
    setActiveTab('recovery')
  }

  const handleOpenIntegrity = (topic: string) => {
    setSelectedTopic(topic)
    setActiveTab('integrity')
  }

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-bold tracking-tight">Topics</h1>
        <p className="text-sm text-muted-foreground">
          Check topics for duplicate positions, recover into a clean topic, and inspect collected content.
        </p>
      </div>

      <Tabs
        value={activeTab}
        onValueChange={(value) => {
          if (value === 'integrity' || value === 'recovery' || value === 'content') {
            setActiveTab(value)
          }
        }}
      >
        <TabsList aria-label="Topic operations">
          <TabsTrigger value="integrity">Integrity checks</TabsTrigger>
          <TabsTrigger value="recovery">Recovery</TabsTrigger>
          <TabsTrigger value="content">Topic content</TabsTrigger>
        </TabsList>

        <TabsContent value="integrity">
          <IntegrityCheckPanel
            selectedTopic={selectedTopic}
            onSelectTopic={setSelectedTopic}
            onOpenRecovery={handleOpenRecovery}
          />
        </TabsContent>

        <TabsContent value="recovery">
          <RecoveryPanel
            selectedTopic={selectedTopic}
            onSelectTopic={setSelectedTopic}
            onOpenIntegrityChecks={handleOpenIntegrity}
          />
        </TabsContent>

        <TabsContent value="content">
          <TopicContentPanel key={selectedTopic ?? 'none'} initialTopic={selectedTopic ?? ''} />
        </TabsContent>
      </Tabs>
    </div>
  )
}
