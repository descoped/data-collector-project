import * as React from 'react'
import { cn } from '@/lib/cn'

/** A page of the workbench: the area it belongs to, what it is, one sentence on what it is for, and its actions. */
export function Page({
  area,
  title,
  lede,
  actions,
  wide,
  children,
}: {
  area: string
  title: React.ReactNode
  lede?: React.ReactNode
  actions?: React.ReactNode
  wide?: boolean
  children: React.ReactNode
}) {
  return (
    <div className={cn('mx-auto w-full px-5 py-6 sm:px-8', wide ? 'max-w-none' : 'max-w-5xl')}>
      <header className="mb-6 flex flex-wrap items-end justify-between gap-x-6 gap-y-3">
        <div className="min-w-0">
          <div className="eyebrow">{area}</div>
          <h1 className="mt-1 text-2xl font-semibold tracking-tight">{title}</h1>
          {lede ? <p className="mt-1.5 max-w-[65ch] text-ink-muted">{lede}</p> : null}
        </div>
        {actions ? <div className="flex flex-wrap items-center gap-2">{actions}</div> : null}
      </header>
      {children}
    </div>
  )
}

/** A titled part of a page, set off by a rule, never by a box of its own. */
export function Section({
  title,
  aside,
  children,
  className,
}: {
  title: React.ReactNode
  aside?: React.ReactNode
  children: React.ReactNode
  className?: string
}) {
  return (
    <section className={cn('border-t border-line pt-4', className)}>
      <div className="mb-3 flex items-baseline justify-between gap-4">
        <h2 className="eyebrow">{title}</h2>
        {aside ? <div className="text-xs text-ink-faint">{aside}</div> : null}
      </div>
      {children}
    </section>
  )
}

/** A short state of something: a word with a mark, coloured by what it means. */
export function Chip({
  tone = 'plain',
  children,
  title,
}: {
  tone?: 'plain' | 'ok' | 'warn' | 'danger' | 'teal'
  children: React.ReactNode
  title?: string
}) {
  const tones = {
    plain: 'bg-sunken text-ink-muted',
    ok: 'bg-ok-wash text-ok',
    warn: 'bg-warn-wash text-warn',
    danger: 'bg-danger-wash text-danger',
    teal: 'bg-teal-wash text-accent-foreground',
  }
  return (
    <span
      title={title}
      className={cn('inline-flex items-center gap-1.5 rounded-sm px-1.5 py-0.5 font-mono text-xs', tones[tone])}
    >
      {children}
    </span>
  )
}

/** What a part of the page says when it has nothing to show, or could not get it. */
export function Notice({
  tone = 'plain',
  title,
  children,
}: {
  tone?: 'plain' | 'warn' | 'danger'
  title: string
  children?: React.ReactNode
}) {
  const tones = {
    plain: 'border-line bg-sunken text-ink-muted',
    warn: 'border-warn/40 bg-warn-wash text-ink',
    danger: 'border-danger/40 bg-danger-wash text-ink',
  }
  return (
    <div role={tone === 'danger' ? 'alert' : 'status'} className={cn('rounded-md border px-4 py-3', tones[tone])}>
      <div className="font-medium text-ink">{title}</div>
      {children ? <div className="mt-1 text-sm">{children}</div> : null}
    </div>
  )
}
