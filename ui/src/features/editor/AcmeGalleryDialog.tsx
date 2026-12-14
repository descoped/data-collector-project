import * as React from 'react'
import { FileCode2, Search } from 'lucide-react'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { ScrollArea } from '@/components/ui/scroll-area'
import { ACME_GALLERY, type AcmeGalleryEntry } from '@/generated/acme-gallery'

export interface AcmeGalleryDialogProps {
  open: boolean
  onOpenChange: (open: boolean) => void
  onSelect: (entry: AcmeGalleryEntry) => void
}

export function AcmeGalleryDialog({ open, onOpenChange, onSelect }: AcmeGalleryDialogProps) {
  const [filter, setFilter] = React.useState('')

  const filtered = React.useMemo(() => {
    const q = filter.trim().toLowerCase()
    if (!q) return ACME_GALLERY
    return ACME_GALLERY.filter(
      (item) =>
        item.id.toLowerCase().includes(q) ||
        item.title.toLowerCase().includes(q) ||
        item.summary.toLowerCase().includes(q) ||
        item.mode.toLowerCase().includes(q),
    )
  }, [filter])

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="max-w-2xl">
        <DialogHeader>
          <DialogTitle>Acme example gallery</DialogTitle>
          <DialogDescription>
            Choose one of the {ACME_GALLERY.length} bundled Acme specifications. Selecting one loads its text into the editor and pairs its saved answers into Dry run.
          </DialogDescription>
        </DialogHeader>

        <div className="space-y-3">
          <div className="space-y-1">
            <Label htmlFor="acme-gallery-filter" className="sr-only">
              Filter Acme examples
            </Label>
            <div className="relative">
              <Search
                className="pointer-events-none absolute left-2.5 top-2.5 h-4 w-4 text-muted-foreground"
                aria-hidden="true"
              />
              <Input
                id="acme-gallery-filter"
                value={filter}
                onChange={(event) => setFilter(event.target.value)}
                placeholder="Filter examples by name or purpose..."
                className="pl-8"
              />
            </div>
          </div>

          <ScrollArea className="h-80 pr-2">
            {filtered.length === 0 ? (
              <p className="p-4 text-sm text-muted-foreground">No Acme examples match that filter.</p>
            ) : (
              <ul className="space-y-2" aria-label="Acme specifications">
                {filtered.map((entry) => (
                  <li
                    key={entry.id}
                    className="flex flex-col gap-2 rounded-md border border-border bg-background p-3 sm:flex-row sm:items-center sm:justify-between"
                  >
                    <div className="min-w-0 space-y-1">
                      <div className="flex flex-wrap items-center gap-2">
                        <FileCode2 className="h-4 w-4 shrink-0 text-primary" aria-hidden="true" />
                        <span className="font-mono text-sm font-semibold">{entry.id}</span>
                        <Badge variant="secondary">{entry.mode}</Badge>
                        <span className="text-xs text-muted-foreground">
                          {entry.savedAnswers.length > 0
                            ? `${entry.savedAnswers.length} saved answer${entry.savedAnswers.length === 1 ? '' : 's'}`
                            : 'No saved answer'}
                        </span>
                      </div>
                      <p className="text-sm text-muted-foreground">{entry.summary}</p>
                    </div>

                    <Button
                      type="button"
                      size="sm"
                      className="shrink-0 self-start sm:self-center"
                      onClick={() => {
                        onSelect(entry)
                        onOpenChange(false)
                      }}
                    >
                      Open
                    </Button>
                  </li>
                ))}
              </ul>
            )}
          </ScrollArea>
        </div>
      </DialogContent>
    </Dialog>
  )
}
