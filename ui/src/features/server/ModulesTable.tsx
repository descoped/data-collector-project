import { useMemo, useState } from 'react'
import { Boxes, Search } from 'lucide-react'
import type { ServerModuleInfo } from '@/api/types'
import { StatePanel } from '@/components/shared/StatePanel'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'

export interface ModulesTableProps {
  modules: ServerModuleInfo[] | undefined
}

export function ModulesTable({ modules }: ModulesTableProps) {
  const [query, setQuery] = useState('')
  const list = useMemo(() => modules ?? [], [modules])

  const filtered = useMemo(() => {
    const needle = query.trim().toLowerCase()
    if (!needle) return list
    return list.filter(
      (mod) =>
        mod.moduleName.toLowerCase().includes(needle) ||
        mod.groupId.toLowerCase().includes(needle) ||
        mod.artifactId.toLowerCase().includes(needle) ||
        mod.version.toLowerCase().includes(needle),
    )
  }, [list, query])

  return (
    <Card className="min-w-0">
      <CardHeader>
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div>
            <CardTitle className="flex items-center gap-2">
              <Boxes className="h-4 w-4 text-primary" aria-hidden="true" />
              <span>Loaded modules</span>
            </CardTitle>
            <CardDescription>
              Java modules and artifacts loaded by this dc server ({filtered.length} of {list.length}).
            </CardDescription>
          </div>
          {list.length > 0 ? (
            <div className="w-full sm:w-72">
              <Label htmlFor="modules-filter" className="sr-only">
                Filter modules
              </Label>
              <div className="relative">
                <Search
                  className="pointer-events-none absolute top-1/2 left-2.5 h-4 w-4 -translate-y-1/2 text-muted-foreground"
                  aria-hidden="true"
                />
                <Input
                  id="modules-filter"
                  type="search"
                  value={query}
                  onChange={(event) => setQuery(event.target.value)}
                  placeholder="Filter by module, group, artifact, version…"
                  className="pl-8"
                />
              </div>
            </div>
          ) : null}
        </div>
      </CardHeader>
      <CardContent>
        {list.length === 0 ? (
          <StatePanel
            variant="empty"
            title="No modules reported"
            description="The server did not list any loaded modules in /health."
          />
        ) : filtered.length === 0 ? (
          <StatePanel
            variant="empty"
            title="No matching modules"
            description={`No module matches "${query.trim()}".`}
            action={
              <Button type="button" variant="outline" size="sm" onClick={() => setQuery('')}>
                Clear filter
              </Button>
            }
          />
        ) : (
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>Module</TableHead>
                <TableHead>Group ID</TableHead>
                <TableHead>Artifact ID</TableHead>
                <TableHead>Version</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {filtered.map((mod) => (
                <TableRow key={`${mod.moduleName}-${mod.groupId}-${mod.artifactId}-${mod.version}`}>
                  <TableCell className="font-mono text-xs font-medium">{mod.moduleName}</TableCell>
                  <TableCell className="font-mono text-xs text-muted-foreground">{mod.groupId}</TableCell>
                  <TableCell className="font-mono text-xs">{mod.artifactId}</TableCell>
                  <TableCell className="whitespace-nowrap font-mono text-xs">{mod.version}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
      </CardContent>
    </Card>
  )
}
