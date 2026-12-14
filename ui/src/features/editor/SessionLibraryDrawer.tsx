import * as React from 'react'
import { AlertTriangle, Download, FolderOpen, Save, Trash2 } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { ScrollArea } from '@/components/ui/scroll-area'
import { Sheet, SheetContent, SheetDescription, SheetTitle } from '@/components/ui/sheet'
import { sessionStore, type SessionSavedSpec } from '@/lib/session-store'
import { downloadSpecificationFile } from './uses-helper'

export interface SessionLibraryDrawerProps {
  open: boolean
  onOpenChange: (open: boolean) => void
  currentText: string
  suggestedName: string
  onOpenSpec: (spec: SessionSavedSpec) => void
}

export function SessionLibraryDrawer({
  open,
  onOpenChange,
  currentText,
  suggestedName,
  onOpenSpec,
}: SessionLibraryDrawerProps) {
  const [nameOverride, setNameOverride] = React.useState<string | null>(null)
  const [savedSpecs, setSavedSpecs] = React.useState<SessionSavedSpec[]>(() =>
    sessionStore.listSavedSpecs(),
  )
  const [statusMessage, setStatusMessage] = React.useState<string | null>(null)

  React.useEffect(() => {
    return sessionStore.subscribe(() => {
      setSavedSpecs(sessionStore.listSavedSpecs())
    })
  }, [])

  const effectiveName = nameOverride ?? suggestedName

  const handleOpenChange = (nextOpen: boolean) => {
    if (!nextOpen) {
      setNameOverride(null)
      setStatusMessage(null)
    }
    onOpenChange(nextOpen)
  }

  const handleSave = (event: React.FormEvent) => {
    event.preventDefault()
    if (!currentText.trim()) {
      setStatusMessage('Enter specification text before saving.')
      return
    }
    const saved = sessionStore.saveSpec(effectiveName || suggestedName, currentText)
    setStatusMessage(`Saved "${saved.name}" for this tab.`)
  }

  return (
    <Sheet open={open} onOpenChange={handleOpenChange}>
      <SheetContent side="right" className="w-80 max-w-[92vw] sm:w-96">
        <SheetTitle className="text-base font-semibold">Session library</SheetTitle>
        <SheetDescription className="mt-1 text-xs text-muted-foreground">
          Save, reopen, or download specifications during this session.
        </SheetDescription>

        {/* FR-25 & FR-47: Prominent in-memory warning */}
        <div
          role="note"
          className="mt-3 flex items-start gap-2 rounded-md border border-amber-700/40 bg-amber-50 p-3 text-xs text-amber-950 dark:border-amber-400/40 dark:bg-amber-950/40 dark:text-amber-100"
        >
          <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <p>
            Saved specifications live only in memory for this tab. Closing or reloading the tab loses them — download a{' '}
            <code className="font-mono">.dc</code> file to keep a copy.
          </p>
        </div>

        <form onSubmit={handleSave} className="mt-4 space-y-2 border-b border-border pb-4">
          <Label htmlFor="session-spec-name">Save current text as</Label>
          <div className="flex gap-2">
            <Input
              id="session-spec-name"
              value={effectiveName}
              onChange={(event) => setNameOverride(event.target.value)}
              placeholder="my-specification"
            />
            <Button type="submit" size="sm" className="shrink-0">
              <Save className="h-4 w-4" aria-hidden="true" />
              <span>Save</span>
            </Button>
          </div>
          {statusMessage ? (
            <p role="status" className="text-xs text-muted-foreground">
              {statusMessage}
            </p>
          ) : null}
        </form>

        <div className="mt-4 flex min-h-0 flex-1 flex-col">
          <h3 className="mb-2 text-xs font-semibold uppercase tracking-wide text-muted-foreground">
            Saved in this tab ({savedSpecs.length})
          </h3>
          {savedSpecs.length === 0 ? (
            <p className="text-sm text-muted-foreground">
              Nothing saved yet. Give the current specification a name above to keep it for this tab.
            </p>
          ) : (
            <ScrollArea className="flex-1 pr-1">
              <ul className="space-y-2" aria-label="Saved session specifications">
                {savedSpecs.map((spec) => (
                  <li
                    key={spec.id}
                    className="space-y-2 rounded-md border border-border bg-background p-3"
                  >
                    <div className="min-w-0">
                      <p className="truncate font-mono text-sm font-medium">{spec.name}</p>
                      <p className="text-xs text-muted-foreground">
                        Saved {new Date(spec.savedAtMs).toLocaleTimeString()}
                      </p>
                    </div>
                    <div className="flex flex-wrap gap-1.5">
                      <Button
                        type="button"
                        variant="outline"
                        size="sm"
                        onClick={() => {
                          onOpenSpec(spec)
                          handleOpenChange(false)
                        }}
                      >
                        <FolderOpen className="h-3.5 w-3.5" aria-hidden="true" />
                        <span>Open</span>
                      </Button>
                      <Button
                        type="button"
                        variant="outline"
                        size="sm"
                        onClick={() => downloadSpecificationFile(spec.name, spec.text)}
                      >
                        <Download className="h-3.5 w-3.5" aria-hidden="true" />
                        <span>Download</span>
                      </Button>
                      <Button
                        type="button"
                        variant="outline"
                        size="sm"
                        aria-label={`Delete ${spec.name}`}
                        onClick={() => sessionStore.deleteSavedSpec(spec.id)}
                      >
                        <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                        <span>Delete</span>
                      </Button>
                    </div>
                  </li>
                ))}
              </ul>
            </ScrollArea>
          )}
        </div>
      </SheetContent>
    </Sheet>
  )
}
