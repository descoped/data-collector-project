import * as React from 'react'
import { ChevronDown, ChevronRight } from 'lucide-react'
import { cn } from '@/lib/cn'
import type { JsonStep } from './json-path'

export interface JsonPick {
  label: string
  /** Whether this choice can be made at the node: a list for the items, a plain value for a key. */
  accepts: (value: unknown, path: JsonStep[]) => boolean
  onPick: (path: JsonStep[], value: unknown) => void
}

const MOST_CHILDREN = 60

function preview(value: unknown): string {
  if (value === null) return 'null'
  if (typeof value === 'string') return JSON.stringify(value.length > 80 ? `${value.slice(0, 80)}…` : value)
  return String(value)
}

function Node({
  name,
  value,
  path,
  depth,
  picks,
  marked,
}: {
  name: string | null
  value: unknown
  path: JsonStep[]
  depth: number
  picks: JsonPick[]
  marked: Array<{ path: JsonStep[]; label: string }>
}) {
  const isList = Array.isArray(value)
  const isObject = value !== null && typeof value === 'object' && !isList
  const mark = marked.find((m) => JSON.stringify(m.path) === JSON.stringify(path))
  // the element a list shows stands for the list, so it is open where its list is; what is marked is always shown
  const last = path[path.length - 1]
  const openAtFirst = depth < 2 || (depth < 4 && last !== undefined && 'each' in last)
  const [chosen, setChosen] = React.useState<boolean | null>(null)
  const open = chosen ?? (openAtFirst || mark !== undefined)
  const setOpen = (value: boolean) => setChosen(value)
  const offered = picks.filter((pick) => pick.accepts(value, path))

  const head = (
    <div
      className={cn(
        'group flex min-h-6 items-center gap-1.5 rounded-sm pr-1 font-mono text-[0.8125rem] leading-6',
        mark ? 'bg-teal-wash' : 'hover:bg-sunken',
      )}
      style={{ paddingLeft: `${depth * 0.875}rem` }}
    >
      {isList || isObject ? (
        <button
          type="button"
          onClick={() => setOpen(!open)}
          aria-expanded={open}
          aria-label={open ? 'Close' : 'Open'}
          className="text-ink-faint hover:text-ink"
        >
          {open ? <ChevronDown className="h-3.5 w-3.5" /> : <ChevronRight className="h-3.5 w-3.5" />}
        </button>
      ) : (
        <span className="inline-block w-3.5" />
      )}
      {name !== null ? <span className="text-ink">{name}</span> : null}
      {isList ? (
        <span className="text-ink-faint">
          list of {(value as unknown[]).length}
        </span>
      ) : isObject ? (
        <span className="text-ink-faint">{Object.keys(value as object).length} fields</span>
      ) : (
        <span className="min-w-0 truncate text-ink-muted">{preview(value)}</span>
      )}
      {mark ? <span className="eyebrow text-accent-foreground">{mark.label}</span> : null}
      <span className="ml-auto hidden shrink-0 gap-1 group-hover:flex group-focus-within:flex">
        {offered.map((pick) => (
          <button
            key={pick.label}
            type="button"
            onClick={() => pick.onPick(path, value)}
            className="rounded-sm border border-teal/50 bg-surface px-1.5 font-sans text-xs text-accent-foreground hover:bg-teal-wash"
          >
            {pick.label}
          </button>
        ))}
      </span>
    </div>
  )

  if (!open || (!isList && !isObject)) return head

  if (isList) {
    const list = value as unknown[]
    // one element stands for the list: an item is read by the same query whichever one it is
    return (
      <div>
        {head}
        {list.length > 0 ? (
          <Node
            name="each"
            value={list[0]}
            path={[...path, { each: true }]}
            depth={depth + 1}
            picks={picks}
            marked={marked}
          />
        ) : null}
      </div>
    )
  }

  const entries = Object.entries(value as Record<string, unknown>)
  return (
    <div>
      {head}
      {entries.slice(0, MOST_CHILDREN).map(([key, child]) => (
        <Node
          key={key}
          name={key}
          value={child}
          path={[...path, { field: key }]}
          depth={depth + 1}
          picks={picks}
          marked={marked}
        />
      ))}
      {entries.length > MOST_CHILDREN ? (
        <div className="font-mono text-xs text-ink-faint" style={{ paddingLeft: `${(depth + 1) * 0.875 + 1.25}rem` }}>
          and {entries.length - MOST_CHILDREN} more fields
        </div>
      ) : null}
    </div>
  )
}

/**
 * A JSON answer of a source as a tree. A list shows one of its elements, since the query that reads one reads all.
 * Each node offers the choices it can take, and a choice gives the node's path, from which the query is written.
 * The document is shown as text only: nothing of it is ever put into the page as markup.
 */
export function JsonTree({
  value,
  picks = [],
  marked = [],
}: {
  value: unknown
  picks?: JsonPick[]
  marked?: Array<{ path: JsonStep[]; label: string }>
}) {
  return (
    <div className="overflow-x-auto py-1">
      <Node name={null} value={value} path={[]} depth={0} picks={picks} marked={marked} />
    </div>
  )
}
