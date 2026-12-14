import { useSyncExternalStore } from 'react'
import { useNavigate } from '@tanstack/react-router'
import { RotateCcw } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { sessionStore } from '@/lib/session-store'

export interface RunAgainButtonProps {
  taskId?: string | null
  specificationId: string
  name?: string
  size?: 'sm' | 'default'
  compactNotice?: boolean
}

const RESUME_NOTICE = 'This run goes on where the last one ended'

export function RunAgainButton({
  taskId,
  specificationId,
  name,
  size = 'sm',
  compactNotice = false,
}: RunAgainButtonProps) {
  const navigate = useNavigate()

  const recorded = useSyncExternalStore(
    (listener) => sessionStore.subscribe(listener),
    () => sessionStore.getRecordedRun(taskId, specificationId),
  )

  const handleRunAgain = () => {
    if (!recorded) return
    sessionStore.loadIntoEditor({
      text: recorded.specificationText,
      label: name || recorded.specificationId,
      settings: recorded.settings,
      resumeNotice: RESUME_NOTICE,
    })
    void navigate({ to: '/editor' })
  }

  if (!recorded) {
    return (
      <div className="inline-flex flex-col items-start gap-0.5">
        <Button
          type="button"
          variant="outline"
          size={size}
          disabled
          title="The specification text and parameter values were lost on page reload."
        >
          <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" />
          <span>Run again</span>
        </Button>
        <span className="text-xs text-muted-foreground">
          {compactNotice
            ? 'Text and parameter values lost on page reload.'
            : 'Specification text and parameter values were lost on page reload.'}
        </span>
      </div>
    )
  }

  return (
    <Button type="button" variant="outline" size={size} onClick={handleRunAgain}>
      <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" />
      <span>Run again</span>
    </Button>
  )
}
