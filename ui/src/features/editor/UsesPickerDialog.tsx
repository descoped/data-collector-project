import { useQuery } from '@tanstack/react-query'
import { Check, Plus } from 'lucide-react'
import { languageListQueryOptions } from '@/api/queries'
import { DcApiError } from '@/api/types'
import { StatePanel } from '@/components/shared/StatePanel'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { ScrollArea } from '@/components/ui/scroll-area'

export interface UsesPickerDialogProps {
  open: boolean
  onOpenChange: (open: boolean) => void
  currentUses: Array<{ feature: string; version: string }>
  onAddFeature: (feature: string, version: string) => void
}

export function UsesPickerDialog({
  open,
  onOpenChange,
  currentUses,
  onAddFeature,
}: UsesPickerDialogProps) {
  const languageQuery = useQuery({
    ...languageListQueryOptions(),
    enabled: open,
  })

  const usableFeatures = (languageQuery.data?.features ?? []).filter((f) => f.feature !== 'core')

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="max-w-xl">
        <DialogHeader>
          <DialogTitle>Pick features for uses</DialogTitle>
          <DialogDescription>
            Only features installed on this server are offered. Core is always included and never listed on the uses line.
          </DialogDescription>
        </DialogHeader>

        {languageQuery.isLoading ? (
          <StatePanel
            variant="loading"
            title="Loading installed features"
            description="Reading GET /language from this server."
          />
        ) : languageQuery.isError ? (
          <StatePanel
            variant="error"
            title="Could not read installed features"
            description={
              languageQuery.error instanceof DcApiError
                ? languageQuery.error.message
                : 'Check that dc is reachable and try again.'
            }
          />
        ) : usableFeatures.length === 0 ? (
          <StatePanel
            variant="empty"
            title="No optional features listed"
            description="The server returned no non-core features on /language."
          />
        ) : (
          <ScrollArea className="max-h-80 pr-2">
            <ul className="space-y-2" aria-label="Installed server features">
              {usableFeatures.map((item) => {
                const active = currentUses.some(
                  (u) => u.feature === item.feature && u.version === item.version,
                )
                return (
                  <li
                    key={`${item.feature}@${item.version}`}
                    className="flex flex-col gap-2 rounded-md border border-border bg-background p-3 sm:flex-row sm:items-center sm:justify-between"
                  >
                    <div className="min-w-0 space-y-0.5">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="font-mono text-sm font-semibold">
                          {item.feature} {item.version}
                        </span>
                        <Badge variant="secondary">{item.kind}</Badge>
                      </div>
                      <p className="text-xs text-muted-foreground">{item.title}</p>
                    </div>
                    <Button
                      type="button"
                      size="sm"
                      variant={active ? 'secondary' : 'default'}
                      className="shrink-0 self-start sm:self-center"
                      onClick={() => onAddFeature(item.feature, item.version)}
                    >
                      {active ? (
                        <>
                          <Check className="h-3.5 w-3.5" aria-hidden="true" />
                          <span>In uses</span>
                        </>
                      ) : (
                        <>
                          <Plus className="h-3.5 w-3.5" aria-hidden="true" />
                          <span>Add to uses</span>
                        </>
                      )}
                    </Button>
                  </li>
                )
              })}
            </ul>
          </ScrollArea>
        )}
      </DialogContent>
    </Dialog>
  )
}
