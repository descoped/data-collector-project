/** A step of the way to a node of a JSON document: a field of an object, or the elements of a list. */
export type JsonStep = { field: string } | { each: true }

/** The jq query that reads the node at the end of a path: `.orders[]`, `.paging.next`, `.["odd name"]`. */
export function jqOf(path: JsonStep[]): string {
  if (path.length === 0) return '.'
  let query = ''
  for (const step of path) {
    if ('each' in step) {
      query += '[]'
    } else if (/^[A-Za-z_][A-Za-z0-9_]*$/.test(step.field)) {
      query += `.${step.field}`
    } else {
      query += `${query === '' ? '.' : ''}[${JSON.stringify(step.field)}]`
    }
  }
  return query.startsWith('.') ? query : `.${query}`
}

/** A path within an item, read from the item: the steps after the first list of the path to it. */
export function relativeTo(path: JsonStep[], base: JsonStep[]): JsonStep[] | null {
  if (path.length < base.length) return null
  for (let i = 0; i < base.length; i++) {
    if (JSON.stringify(path[i]) !== JSON.stringify(base[i])) return null
  }
  return path.slice(base.length)
}
