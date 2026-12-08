import { createStaticSite } from '@krantho/static'
import { initServerLoader } from '@krantho/ui-react/server'
import config from '../krantho.config'
import { collections } from '../krantho.collections'

// Pages read the markdown in ../docs through the site's loader. A link to another file of docs/
// (concepts.md#the-stream-and-its-guarantees) becomes that page's address, under the path the site is served under, so the files
// read the same on GitHub and on the site. An image with copies in public/_krantho/images/ is shown as a <picture>,
// and `sizes` is how wide the page shows it: the width of the text of a docs page (about 54rem on a wide window) once the window has room for the sidebar
// beside it, else the window's width.
export const site = createStaticSite({
  config,
  collections,
  images: { sizes: '(min-width: 65rem) 54rem, 100vw' },
})
initServerLoader(site.loader, { ...site.rendering, resolveUrl: resolveRepositoryUrl })

/** The repository's files on GitHub, where a link from docs/ to a file that is not a document leads */
const REPOSITORY = 'https://github.com/descoped/data-collector-project'

/** The folder of each collection in the repository */
const folderOf: Record<string, string> = { docs: 'docs', user: 'docs/user', language: 'docs/language', developer: 'docs/developer' }

/**
 * A link as GitHub reads it: to another document, that document's page (krantho's resolver); to any other file of
 * the repository (`../CHANGELOG.md`, `api-1.json`, `../../examples/specs`), that file on GitHub, as the repository
 * shows it, since the site serves only the documents.
 */
function resolveRepositoryUrl(url: string, source: { collection: string; slug: string }): string {
  const folder = folderOf[source.collection]
  if (!folder || /^([a-z][a-z0-9+.-]*:|\/|#)/i.test(url)) return site.rendering.resolveUrl(url, source)
  const [path = '', anchor] = url.split('#', 2)
  const parts = `${folder}/${path}`.split('/')
  const resolved: string[] = []
  for (const part of parts) {
    if (part === '..') resolved.pop()
    else if (part !== '.' && part !== '') resolved.push(part)
  }
  const file = resolved.join('/')
  const isDocument = file.startsWith('docs/') && file.endsWith('.md')
  if (isDocument) return site.rendering.resolveUrl(url, source)
  const kind = /\.[\w]+$/.test(file) ? 'blob' : 'tree'
  return `${REPOSITORY}/${kind}/master/${file}${anchor ? `#${anchor}` : ''}`
}

/** The collections that hold documentation pages, in the order the sidebar shows them */
export const docCollections = ['docs', 'user', 'language', 'developer'] as const
export type DocCollection = (typeof docCollections)[number]

/** The sidebar's heading of each collection */
const groupOf: Record<DocCollection, string> = {
  docs: 'Start here',
  user: 'Using dc',
  language: 'The specification language',
  developer: 'Developing with dc',
}

/** A docs page as the sidebar and the pager list it */
export interface DocLink {
  collection: DocCollection
  slug: string
  title: string
  href: string
  group: string
  /** The sidebar's subgroup the page is indented under, from its front matter; none for a page on its own */
  section?: string
}

/**
 * The address of a docs page: docs/README.md is the documentation's home page, and docs/language/README.md the
 * language's
 */
export function docHref(collection: DocCollection, slug: string): string {
  if (collection === 'docs') return slug === 'index' ? '/docs/' : `/docs/${slug}/`
  return slug === 'index' ? `/docs/${collection}/` : `/docs/${collection}/${slug}/`
}

const orderOf = (fields: Record<string, unknown>): number =>
  typeof fields.order === 'number' ? fields.order : Number.MAX_SAFE_INTEGER

/** The published docs pages in reading order: each collection in turn, its pages by `order`, then title */
export async function docLinks(): Promise<DocLink[]> {
  const links: DocLink[] = []
  for (const collection of docCollections) {
    const docs = await site.loader.listPublishedSummaries(collection)
    const sorted = [...docs].sort(
      (a, b) =>
        orderOf(a.fields) - orderOf(b.fields) || String(a.fields.title).localeCompare(String(b.fields.title)),
    )
    for (const doc of sorted) {
      links.push({
        collection,
        slug: doc.slug,
        title: String(doc.fields.title),
        href: docHref(collection, doc.slug),
        group: groupOf[collection],
        ...(typeof doc.fields.section === 'string' ? { section: doc.fields.section } : {}),
      })
    }
  }
  return links
}
