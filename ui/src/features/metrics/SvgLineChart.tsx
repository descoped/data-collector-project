import * as React from 'react'
import { ChevronDown, ChevronUp } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { cn } from '@/lib/cn'

export interface ChartSeries {
  key: string
  label: string
  /** High-contrast Tailwind stroke class (light + dark). */
  strokeClass: string
  /** Optional dash pattern so series never rely on colour alone (FR-41). */
  dashArray?: string
}

export interface ChartPoint {
  timestampMs: number
  values: Record<string, number | null>
}

export interface SvgLineChartProps {
  title: string
  subtitle?: string
  unit?: string
  points: ChartPoint[]
  series: ChartSeries[]
  valueFormatter?: (value: number) => string
}

const VIEW_WIDTH = 600
const VIEW_HEIGHT = 180
const PAD_LEFT = 54
const PAD_RIGHT = 14
const PAD_TOP = 14
const PAD_BOTTOM = 28

function formatClock(ms: number): string {
  return new Date(ms).toLocaleTimeString([], {
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hour12: false,
  })
}

function defaultFormatValue(value: number): string {
  if (!Number.isFinite(value)) return '—'
  if (Math.abs(value) >= 100) return value.toFixed(0)
  if (Math.abs(value) >= 10) return value.toFixed(1)
  if (Math.abs(value) >= 1) return value.toFixed(2)
  if (value === 0) return '0'
  return value.toFixed(3)
}

export function SvgLineChart({
  title,
  subtitle,
  unit = '',
  points,
  series,
  valueFormatter = defaultFormatValue,
}: SvgLineChartProps) {
  const [showTable, setShowTable] = React.useState(false)
  const tableId = React.useId()

  const plotWidth = VIEW_WIDTH - PAD_LEFT - PAD_RIGHT
  const plotHeight = VIEW_HEIGHT - PAD_TOP - PAD_BOTTOM

  let maxVal = 0
  let hasAnyValue = false
  for (const pt of points) {
    for (const s of series) {
      const v = pt.values[s.key]
      if (typeof v === 'number' && Number.isFinite(v)) {
        hasAnyValue = true
        if (v > maxVal) maxVal = v
      }
    }
  }

  const yMax = maxVal > 0 ? maxVal * 1.15 : 1
  const yMid = yMax / 2

  const xForIndex = (index: number): number => {
    if (points.length <= 1) return PAD_LEFT + plotWidth / 2
    return PAD_LEFT + (index / (points.length - 1)) * plotWidth
  }

  const yForValue = (value: number): number => {
    const clamped = Math.max(0, Math.min(yMax, value))
    return PAD_TOP + plotHeight - (clamped / yMax) * plotHeight
  }

  const latestPoint = points.length > 0 ? points[points.length - 1] : null

  const formatWithUnit = (val: number | null | undefined): string => {
    if (val === null || val === undefined || !Number.isFinite(val)) return '—'
    const formatted = valueFormatter(val)
    return unit ? `${formatted} ${unit}` : formatted
  }

  const summaryText = series
    .map((s) => `${s.label}: ${formatWithUnit(latestPoint?.values[s.key])}`)
    .join('; ')

  const startLabel = points.length > 0 ? formatClock(points[0]!.timestampMs) : ''
  const endLabel = points.length > 1 ? formatClock(points[points.length - 1]!.timestampMs) : ''

  const recentRows = points.slice(-10).reverse()

  return (
    <div className="space-y-3 rounded-lg border border-border bg-card p-4">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div className="min-w-0 space-y-0.5">
          <h3 className="text-sm font-semibold text-card-foreground">{title}</h3>
          {subtitle ? <p className="text-xs text-muted-foreground">{subtitle}</p> : null}
        </div>

        <Button
          type="button"
          variant="ghost"
          size="sm"
          aria-expanded={showTable}
          aria-controls={tableId}
          onClick={() => setShowTable((prev) => !prev)}
        >
          {showTable ? (
            <>
              <ChevronUp className="h-3.5 w-3.5" aria-hidden="true" />
              <span>Hide values</span>
            </>
          ) : (
            <>
              <ChevronDown className="h-3.5 w-3.5" aria-hidden="true" />
              <span>Show values</span>
            </>
          )}
        </Button>
      </div>

      {/* Legend with distinct line patterns + latest numeric values */}
      <div className="flex flex-wrap gap-x-4 gap-y-1.5 text-xs">
        {series.map((s) => (
          <div key={s.key} className="flex items-center gap-1.5">
            <svg width="20" height="10" viewBox="0 0 20 10" aria-hidden="true" className="shrink-0">
              <line
                x1="1"
                y1="5"
                x2="19"
                y2="5"
                strokeWidth="2.5"
                strokeDasharray={s.dashArray}
                strokeLinecap="round"
                className={s.strokeClass}
              />
            </svg>
            <span className="text-muted-foreground">{s.label}:</span>
            <span className="font-mono font-semibold tabular-nums text-foreground">
              {formatWithUnit(latestPoint?.values[s.key])}
            </span>
          </div>
        ))}
      </div>

      <div className="w-full">
        <svg
          role="img"
          aria-label={`${title}. ${summaryText}`}
          viewBox={`0 0 ${VIEW_WIDTH} ${VIEW_HEIGHT}`}
          className="h-44 w-full select-none"
          preserveAspectRatio="none"
        >
          <title>{title}</title>
          <desc>{summaryText}</desc>

          {/* Horizontal gridlines */}
          {[0, yMid, yMax].map((tick, idx) => {
            const y = yForValue(tick)
            return (
              <g key={idx}>
                <line
                  x1={PAD_LEFT}
                  y1={y}
                  x2={VIEW_WIDTH - PAD_RIGHT}
                  y2={y}
                  stroke="currentColor"
                  strokeOpacity={idx === 0 ? 0.25 : 0.12}
                  strokeWidth="1"
                  className="text-muted-foreground"
                />
                <text
                  x={PAD_LEFT - 6}
                  y={y + 4}
                  textAnchor="end"
                  fontSize="10"
                  fill="currentColor"
                  className="font-mono text-muted-foreground"
                >
                  {valueFormatter(tick)}
                </text>
              </g>
            )
          })}

          {/* X-axis timestamps */}
          {startLabel ? (
            <text
              x={PAD_LEFT}
              y={VIEW_HEIGHT - 6}
              textAnchor="start"
              fontSize="10"
              fill="currentColor"
              className="font-mono text-muted-foreground"
            >
              {startLabel}
            </text>
          ) : null}
          {endLabel ? (
            <text
              x={VIEW_WIDTH - PAD_RIGHT}
              y={VIEW_HEIGHT - 6}
              textAnchor="end"
              fontSize="10"
              fill="currentColor"
              className="font-mono text-muted-foreground"
            >
              {endLabel}
            </text>
          ) : null}

          {/* Data series */}
          {hasAnyValue ? (
            series.map((s) => {
              const segments: Array<Array<{ x: number; y: number }>> = []
              let current: Array<{ x: number; y: number }> = []

              points.forEach((pt, idx) => {
                const v = pt.values[s.key]
                if (typeof v === 'number' && Number.isFinite(v)) {
                  current.push({ x: xForIndex(idx), y: yForValue(v) })
                } else if (current.length > 0) {
                  segments.push(current)
                  current = []
                }
              })
              if (current.length > 0) {
                segments.push(current)
              }

              return (
                <g key={s.key}>
                  {segments.map((seg, segIdx) =>
                    seg.length > 1 ? (
                      <polyline
                        key={segIdx}
                        fill="none"
                        strokeWidth="2.2"
                        strokeLinejoin="round"
                        strokeLinecap="round"
                        strokeDasharray={s.dashArray}
                        className={s.strokeClass}
                        points={seg.map((p) => `${p.x.toFixed(1)},${p.y.toFixed(1)}`).join(' ')}
                      />
                    ) : (
                      <circle
                        key={segIdx}
                        cx={seg[0]!.x}
                        cy={seg[0]!.y}
                        r="3.5"
                        className={cn(s.strokeClass, 'fill-card')}
                        strokeWidth="2"
                      />
                    ),
                  )}
                </g>
              )
            })
          ) : (
            <text
              x={PAD_LEFT + plotWidth / 2}
              y={PAD_TOP + plotHeight / 2}
              textAnchor="middle"
              fontSize="11"
              fill="currentColor"
              className="text-muted-foreground"
            >
              Waiting for observations…
            </text>
          )}
        </svg>
      </div>

      {/* Screen-reader-friendly summary always available, plus toggleable tabular fallback */}
      <div id={tableId} hidden={!showTable}>
        {showTable ? (
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Time</TableHead>
                {series.map((s) => (
                  <TableHead key={s.key}>{unit ? `${s.label} (${unit})` : s.label}</TableHead>
                ))}
              </TableRow>
            </TableHeader>
            <TableBody>
              {recentRows.map((row) => (
                <TableRow key={row.timestampMs}>
                  <TableCell className="whitespace-nowrap font-mono text-xs">{formatClock(row.timestampMs)}</TableCell>
                  {series.map((s) => {
                    const val = row.values[s.key]
                    return (
                      <TableCell key={s.key} className="font-mono text-xs tabular-nums">
                        {val !== null && val !== undefined && Number.isFinite(val) ? valueFormatter(val) : '—'}
                      </TableCell>
                    )
                  })}
                </TableRow>
              ))}
            </TableBody>
          </Table>
        ) : null}
      </div>
    </div>
  )
}
