import { existsSync, readFileSync, readdirSync } from 'node:fs'
import { join } from 'node:path'

/** A collector of the repository, whose README.md is its page in the section "Collectors" */
export interface Collector {
  /** The name of the collector's collection: `collector-` and its folder under collectors/ */
  name: string
  /** Its folder under collectors/, the last part of its page's address (`/docs/collectors/<slug>/`) */
  slug: string
  /** The collector's folder, which holds its README.md */
  directory: string
  /** That folder from the root of the repository, as GitHub shows it */
  folder: string
  /** Kept for reference only: its README's front matter says `deprecated: true` */
  deprecated: boolean
}

/** Whether a README's front matter says `deprecated: true` */
const deprecatedIn = (readme: string): boolean =>
  /^---\n[\s\S]*?^deprecated: true$[\s\S]*?^---$/m.test(readFileSync(readme, 'utf8'))

/** collectors/ itself, whose README.md is the home page of the section */
export const collectorsDirectory = (): string => join(process.cwd(), '..', 'collectors')

/**
 * The collectors of collectors/ that have a README.md, by the name of their folder: each is a collection of its own,
 * since a collection reads one folder: with collectors/README.md they are the group "Collectors", and those whose
 * README says `deprecated: true` the group "Deprecated collectors". A collector added to collectors/ with its README
 * joins its group without a change here.
 */
export function collectors(): Collector[] {
  const root = collectorsDirectory()
  if (!existsSync(root)) return []
  return readdirSync(root, { withFileTypes: true })
    .filter((entry) => entry.isDirectory() && existsSync(join(root, entry.name, 'README.md')))
    .map((entry) => entry.name)
    .sort()
    .map((slug) => ({
      name: `collector-${slug}`,
      slug,
      directory: join(root, slug),
      folder: `collectors/${slug}`,
      deprecated: deprecatedIn(join(root, slug, 'README.md')),
    }))
}
