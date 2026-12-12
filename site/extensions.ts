import { existsSync, readdirSync } from 'node:fs'
import { join } from 'node:path'

/** A plug-in of the repository whose module keeps the reference of its language in its docs/ folder */
export interface Extension {
  /** The name of the plug-in's collection: `plugin-` and its folder under plugins/, `<kind>-<name>` */
  name: string
  /** The plug-in's docs/ folder, which holds its reference, `<feature>.md` */
  directory: string
  /** That folder from the root of the repository, as GitHub shows it */
  folder: string
}

/**
 * The plug-ins of plugins/ that keep a reference in their docs/ folder, by the name of their folder: each is
 * a collection of its own, since a collection reads one folder, and all of them are the section "Extension languages".
 * A plug-in added to plugins/ with its reference joins the section without a change here.
 */
export function extensions(): Extension[] {
  const plugins = join(process.cwd(), '..', 'plugins')
  if (!existsSync(plugins)) return []
  return readdirSync(plugins, { withFileTypes: true })
    .filter((entry) => entry.isDirectory())
    .map((entry) => entry.name)
    .sort()
    .filter((module) => {
      const docs = join(plugins, module, 'docs')
      return existsSync(docs) && readdirSync(docs).some((file) => file.endsWith('.md'))
    })
    .map((module) => ({
      name: `plugin-${module}`,
      directory: join(plugins, module, 'docs'),
      folder: `plugins/${module}/docs`,
    }))
}
