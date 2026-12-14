import { useState } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { stopTask } from '@/api/endpoints'
import { queryKeys } from '@/api/queries'
import { assertValidTaskUuid } from '@/api/server-workarounds'
import { DcApiError } from '@/api/types'
import { ConfirmDialog } from '@/components/shared/ConfirmDialog'

export interface StopTaskTarget {
  taskId: string
  specificationId: string
  name?: string
}

export interface StopTaskDialogProps {
  target: StopTaskTarget | null
  onClose: () => void
  onStopped?: (target: StopTaskTarget) => void
  onErrorMessage?: (message: string) => void
}

export function StopTaskDialog({ target, onClose, onStopped, onErrorMessage }: StopTaskDialogProps) {
  const queryClient = useQueryClient()
  const [inlineError, setInlineError] = useState<string | null>(null)

  const mutation = useMutation({
    mutationFn: async (taskId: string) => {
      const validId = assertValidTaskUuid(taskId)
      await stopTask(validId)
    },
    onSuccess: async () => {
      const stoppedTarget = target
      setInlineError(null)
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: queryKeys.tasks() }),
        queryClient.invalidateQueries({ queryKey: ['health'] }),
      ])
      onClose()
      if (stoppedTarget) {
        onStopped?.(stoppedTarget)
      }
    },
    onError: (error) => {
      let message: string
      if (error instanceof DcApiError && error.status === 400) {
        message = 'This task is no longer running.'
      } else if (error instanceof DcApiError) {
        message = error.message
      } else if (error instanceof Error) {
        message = error.message
      } else {
        message = 'Could not stop this task.'
      }
      setInlineError(message)
      onErrorMessage?.(message)
    },
  })

  const handleOpenChange = (open: boolean) => {
    if (!open) {
      setInlineError(null)
      mutation.reset()
      onClose()
    }
  }

  const handleConfirm = () => {
    if (!target) return
    setInlineError(null)
    try {
      assertValidTaskUuid(target.taskId)
    } catch (error) {
      const message = error instanceof Error ? error.message : 'The task id is not a valid UUID.'
      setInlineError(message)
      onErrorMessage?.(message)
      return
    }
    mutation.mutate(target.taskId)
  }

  return (
    <ConfirmDialog
      open={target !== null}
      onOpenChange={handleOpenChange}
      title={target ? `Stop task ${target.specificationId}?` : 'Stop task?'}
      confirmLabel={mutation.isPending ? 'Stopping…' : 'Stop task'}
      destructive
      busy={mutation.isPending}
      onConfirm={handleConfirm}
      description={
        target ? (
          <div className="space-y-2">
            <p>
              This cancels the running task <strong className="text-foreground">{target.specificationId}</strong>
              {target.name && target.name !== target.specificationId ? ` (${target.name})` : ''}.
            </p>
            <p className="font-mono text-xs break-all text-foreground">Task ID: {target.taskId}</p>
            <p>The server finishes in-flight writes and records the task as CANCELED in history.</p>
            {inlineError ? (
              <p
                role="alert"
                className="rounded-md border border-red-700/40 bg-red-50 px-3 py-2 text-xs font-medium text-red-900 dark:border-red-400/40 dark:bg-red-950/60 dark:text-red-100"
              >
                {inlineError}
              </p>
            ) : null}
          </div>
        ) : null
      }
    />
  )
}
