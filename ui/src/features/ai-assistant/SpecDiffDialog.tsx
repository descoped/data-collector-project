import * as React from 'react'
import { Check, GitCompareArrows } from 'lucide-react'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { CodeBlock } from '@/components/shared/CodeBlock'
import { themeManager, type ResolvedTheme } from '@/lib/theme'

const LazyMonacoDiffPane = React.lazy(() => import('./MonacoDiffPane'))

function isJsdomEnvironment(): boolean {
  return typeof navigator !== 'undefined' && /jsdom/i.test(navigator.userAgent)
}

export interface SpecDiffDialogProps {
  open: boolean
  onOpenChange: (open: boolean) => void
  title: string
  original: string
  modified: string
  onApply: () => void
}

export function SpecDiffDialog({
  open,
  onOpenChange,
  title,
  original,
  modified,
  onApply,
}: SpecDiffDialogProps) {
  const [resolvedTheme, setResolvedTheme] = React.useState<ResolvedTheme>(() => themeManager.getResolved())

  React.useEffect(() => {
    return themeManager.subscribe((_pref, resolved) => setResolvedTheme(resolved))
  }, [])

  const fallback = (
    <div className="grid grid-cols-1 gap-3 md:grid-cols-2">
      <div className="space-y-1">
        <div className="text-xs font-medium text-muted-foreground">Current editor</div>
        <CodeBlock text={original || '(empty)'} label="Current specification" maxHeightClass="max-h-96" />
      </div>
      <div className="space-y-1">
        <div className="text-xs font-medium text-muted-foreground">Proposed specification</div>
        <CodeBlock text={modified} label="Proposed specification" maxHeightClass="max-h-96" />
      </div>
    </div>
  )

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="max-w-5xl w-[95vw]">
        <DialogHeader>
          <DialogTitle className="flex items-center gap-2">
            <GitCompareArrows className="h-4 w-4 text-primary shrink-0" aria-hidden="true" />
            <span>{title}</span>
          </DialogTitle>
          <DialogDescription>
            Review changes before applying. Applying uses an undoable editor transaction (Ctrl+Z / Cmd+Z reverts).
          </DialogDescription>
        </DialogHeader>

        <div className="min-w-0">
          {isJsdomEnvironment() ? (
            fallback
          ) : (
            <React.Suspense fallback={fallback}>
              <LazyMonacoDiffPane original={original} modified={modified} theme={resolvedTheme} />
            </React.Suspense>
          )}
        </div>

        <DialogFooter className="gap-2">
          <Button type="button" variant="outline" onClick={() => onOpenChange(false)}>
            Close
          </Button>
          <Button
            type="button"
            onClick={() => {
              onApply()
              onOpenChange(false)
            }}
          >
            <Check className="h-4 w-4" aria-hidden="true" />
            <span>Apply to editor</span>
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}
