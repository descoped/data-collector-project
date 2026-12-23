import { useQuery } from '@tanstack/react-query'
import { KeyRound } from 'lucide-react'
import { healthQueryOptions } from '@/api/queries'
import { DcApiError } from '@/api/types'
import { StatePanel } from '@/components/shared/StatePanel'
import { StatusBadge } from '@/components/shared/StatusBadge'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { extractBoundCredentials } from './credential-bindings'

export function CredentialBindingsCard() {
  const configQuery = useQuery(healthQueryOptions({ config: true }, false))

  const bindings = extractBoundCredentials(configQuery.data?.configuration)

  return (
    <Card className="min-w-0">
      <CardHeader>
        <CardTitle className="flex items-center gap-2">
          <KeyRound className="h-4 w-4 text-primary" aria-hidden="true" />
          <span>Credential bindings</span>
        </CardTitle>
        <CardDescription>
          Bound credential names read from masked configuration keys. Secret values are never shown.
        </CardDescription>
      </CardHeader>
      <CardContent className="space-y-4">
        {configQuery.isLoading && !configQuery.data ? (
          <StatePanel
            variant="loading"
            title="Reading credential binding keys"
            description="Checking /health?config key names."
          />
        ) : configQuery.isError ? (
          <StatePanel
            variant="error"
            title="Could not load credential bindings"
            description={
              configQuery.error instanceof DcApiError
                ? configQuery.error.message
                : 'Server not reachable. Check that dc is running.'
            }
            action={
              <Button type="button" variant="outline" size="sm" onClick={() => void configQuery.refetch()}>
                Retry
              </Button>
            }
          />
        ) : bindings.length === 0 ? (
          <StatePanel
            variant="empty"
            title="No bound credentials found"
            description="No data.collector.credentials.<name>.origins or .issuers keys are present in /health?config."
          />
        ) : (
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Credential name</TableHead>
                <TableHead>Binding status</TableHead>
                <TableHead>Configured keys</TableHead>
                <TableHead>Allowed origins / issuers</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {bindings.map((binding) => (
                <TableRow key={binding.name}>
                  <TableCell className="font-mono text-xs font-semibold">{binding.name}</TableCell>
                  <TableCell className="whitespace-nowrap">
                    <StatusBadge tone="success" label="Bound" />
                  </TableCell>
                  <TableCell>
                    <div className="flex flex-wrap gap-1.5">
                      {binding.hasOriginsKey ? <Badge variant="secondary">origins</Badge> : null}
                      {binding.hasIssuersKey ? <Badge variant="secondary">issuers</Badge> : null}
                    </div>
                  </TableCell>
                  <TableCell className="text-xs text-muted-foreground">The server does not provide this</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}

        <div className="rounded-md border border-border bg-muted/40 p-3 text-xs text-muted-foreground">
          <p className="font-medium text-foreground">Missing bindings and allowed origins</p>
          <p className="mt-1">
            The server does not provide this — allowed origins, issuers, and missing credential checks for a specification
            require a read-only server binding endpoint. Only bound credential names are shown here, never secret
            values.
          </p>
        </div>
      </CardContent>
    </Card>
  )
}
