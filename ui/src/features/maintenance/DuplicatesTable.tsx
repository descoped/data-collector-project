import { StatePanel } from '@/components/shared/StatePanel'
import { Badge } from '@/components/ui/badge'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import type { IntegrityDuplicateEntry } from '@/api/types'

export interface DuplicatesTableProps {
  duplicates: IntegrityDuplicateEntry[]
  isLoading: boolean
  errorMessage: string | null
  hasDuplicatesInSummary: boolean
}

export function DuplicatesTable({
  duplicates,
  isLoading,
  errorMessage,
  hasDuplicatesInSummary,
}: DuplicatesTableProps) {
  if (isLoading) {
    return (
      <StatePanel
        variant="loading"
        title="Loading duplicate positions"
        description="Reading the full integrity report for this topic."
      />
    )
  }

  if (errorMessage) {
    return (
      <StatePanel
        variant="error"
        title="Could not load duplicates"
        description={errorMessage}
      />
    )
  }

  if (duplicates.length === 0) {
    return (
      <StatePanel
        variant="empty"
        title="No duplicate positions"
        description={
          hasDuplicatesInSummary
            ? 'The full report did not list individual duplicate entries.'
            : 'Every checked position appeared once in this topic.'
        }
      />
    )
  }

  return (
    <div className="space-y-2">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 className="text-sm font-semibold">Duplicates ({duplicates.length})</h3>
        <span className="text-xs text-muted-foreground">
          Each duplicate position and its recorded message IDs.
        </span>
      </div>
      <div className="max-h-96 overflow-y-auto rounded-md">
        <Table>
          <TableHeader>
            <TableRow>
              <TableHead>Position</TableHead>
              <TableHead className="w-32">Duplicates</TableHead>
              <TableHead>Message IDs</TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {duplicates.map((entry) => (
              <TableRow key={entry.position}>
                <TableCell className="align-top font-mono text-xs break-all">
                  {entry.position}
                </TableCell>
                <TableCell className="align-top">
                  <Badge variant="danger">{entry.duplicateCount}</Badge>
                </TableCell>
                <TableCell className="align-top">
                  {entry.ulid.length > 0 ? (
                    <ul className="flex flex-col gap-1" aria-label={`Message IDs for position ${entry.position}`}>
                      {entry.ulid.map((id) => (
                        <li key={id} className="font-mono text-xs break-all text-foreground">
                          {id}
                        </li>
                      ))}
                    </ul>
                  ) : (
                    <span className="text-xs text-muted-foreground">None listed</span>
                  )}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
    </div>
  )
}
