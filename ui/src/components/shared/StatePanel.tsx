import type * as React from 'react'
import { AlertCircle, Inbox, Loader2 } from 'lucide-react'
import { cn } from '@/lib/cn'

export interface StatePanelProps {
  variant: 'loading' | 'empty' | 'error'
  title: string
  description?: string
  action?: React.ReactNode
  className?: string
}

export function StatePanel({ variant, title, description, action, className }: StatePanelProps) {
  const isError = variant === 'error'
  const isLoading = variant === 'loading'
  const Icon = isLoading ? Loader2 : isError ? AlertCircle : Inbox

  return (
    <div
      role={isError ? 'alert' : 'status'}
      className={cn(
        'flex flex-col items-start gap-2 rounded-lg border p-5 text-sm',
        isError
          ? 'border-red-700/40 bg-red-50 text-red-950 dark:border-red-400/40 dark:bg-red-950/40 dark:text-red-100'
          : 'border-border bg-card text-card-foreground',
        className,
      )}
    >
      <div className="flex items-center gap-2 font-semibold">
        <Icon className={cn('h-4 w-4 shrink-0', isLoading && 'animate-spin')} aria-hidden="true" />
        <span>{title}</span>
      </div>
      {description ? (
        <p className={cn('text-sm', isError ? 'text-red-900 dark:text-red-200' : 'text-muted-foreground')}>
          {description}
        </p>
      ) : null}
      {action ? <div className="pt-1">{action}</div> : null}
    </div>
  )
}
