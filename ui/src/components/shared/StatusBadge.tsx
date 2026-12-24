import { AlertTriangle, CheckCircle2, CircleSlash, Info, Loader2, PauseCircle, XCircle } from 'lucide-react'
import { Badge } from '@/components/ui/badge'
import { cn } from '@/lib/cn'

export type StatusTone = 'success' | 'warning' | 'danger' | 'info' | 'neutral' | 'running'

export interface StatusBadgeProps {
  tone: StatusTone
  label: string
  className?: string
}

const TONE_MAP: Record<StatusTone, { variant: 'success' | 'warning' | 'danger' | 'info' | 'secondary'; icon: typeof CheckCircle2; spin?: boolean }> = {
  success: { variant: 'success', icon: CheckCircle2 },
  warning: { variant: 'warning', icon: AlertTriangle },
  danger: { variant: 'danger', icon: XCircle },
  info: { variant: 'info', icon: Info },
  neutral: { variant: 'secondary', icon: CircleSlash },
  running: { variant: 'info', icon: Loader2, spin: true },
}

export function StatusBadge({ tone, label, className }: StatusBadgeProps) {
  const cfg = TONE_MAP[tone]
  const Icon = cfg.icon
  return (
    <Badge variant={cfg.variant} className={cn('gap-1.5', className)}>
      <Icon className={cn('h-3.5 w-3.5 shrink-0', cfg.spin && 'animate-spin')} aria-hidden="true" />
      <span>{label}</span>
    </Badge>
  )
}

export function PauseBadge({ label, className }: { label: string; className?: string }) {
  return (
    <Badge variant="warning" className={cn('gap-1.5', className)}>
      <PauseCircle className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
      <span>{label}</span>
    </Badge>
  )
}
