import { createStaticSite } from '@krantho/static'
import { initServerLoader } from '@krantho/ui-react/server'
import config from '../krantho.config'
import { collections } from '../krantho.collections'
import { type Collector, collectors } from '../collectors'
import { extensions } from '../extensions'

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
const folderOf: Record<string, string> = {
  docs: 'docs',
  user: 'docs/user',
  language: 'docs/language',
  extensions: 'docs/extensions',
  developer: 'docs/developer',
  ...Object.fromEntries(extensions().map((extension) => [extension.name, extension.folder])),
  collectors: 'collectors',
  ...Object.fromEntries(collectors().map((collector) => [collector.name, collector.folder])),
}
const documentFolders = new Set(Object.values(folderOf))

/**
 * A link as GitHub reads it: to another document, that document's page (krantho's resolver); to any other file of
 * the repository (`../CHANGELOG.md`, `api-1.json`, `../../collectors/brreg/specs`), that file on GitHub, as the repository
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
  const isDocument = file.endsWith('.md') && documentFolders.has(resolved.slice(0, -1).join('/'))
  if (isDocument) return site.rendering.resolveUrl(url, source)
  const kind = /\.[\w]+$/.test(file) ? 'blob' : 'tree'
  return `${REPOSITORY}/${kind}/master/${file}${anchor ? `#${anchor}` : ''}`
}

/**
 * The collections that hold documentation pages, in the order the sidebar shows them: the extension languages, the
 * home page of the section and the reference of each plug-in, stand beside the specification language
 */
export const extensionCollections = ['extensions', ...extensions().map((extension) => extension.name)]

/** The collectors of collectors/, each with its README */
const collectorList = collectors()

/**
 * The collections of the collectors: the home page of the section, the README of each active collector, then of each
 * deprecated one, which the sidebar shows as a group of its own
 */
export const collectorCollections = [
  'collectors',
  ...collectorList.filter((collector) => !collector.deprecated).map((collector) => collector.name),
  ...collectorList.filter((collector) => collector.deprecated).map((collector) => collector.name),
]

export const docCollections = [
  'docs',
  'user',
  'language',
  ...extensionCollections,
  ...collectorCollections,
  'developer',
]
export type DocCollection = string

/** The sidebar's heading of each collection of docs/ */
const groups: Record<string, string> = {
  docs: 'Start here',
  user: 'Using dc',
  language: 'The specification language',
  developer: 'Developing with dc',
}

/**
 * The sidebar's heading of a collection: the extension languages are one group, the collectors another, and the
 * deprecated collectors a third
 */
const groupOf = (collection: DocCollection): string =>
  extensionCollections.includes(collection)
    ? 'Extension languages'
    : collectorList.some((collector) => collector.name === collection && collector.deprecated)
      ? 'Deprecated collectors'
      : collectorCollections.includes(collection)
        ? 'Collectors'
        : (groups[collection] ?? collection)

/** The collector of a collection of collectors/<name>/, or none */
const collectorOf = (collection: DocCollection): Collector | undefined =>
  collectorList.find((collector) => collector.name === collection)

/** The collection of a collector's page, by the last part of its address, its folder under collectors/ */
export function collectorCollectionOf(slug: string): DocCollection | undefined {
  return collectorList.find((collector) => collector.slug === slug)?.name
}

/** A docs page as the sidebar and the pager list it */
export interface DocLink {
  collection: DocCollection
  slug: string
  title: string
  href: string
  group: string
  /** Its place in its group, from its front matter */
  order: number
  /** What the page is, from its front matter */
  description?: string
}

/**
 * The address of a docs page: docs/README.md is the documentation's home page, and docs/language/README.md the
 * language's; collectors/README.md is the collectors' home page, and collectors/<name>/README.md a collector's page
 */
export function docHref(collection: DocCollection, slug: string): string {
  if (collection === 'docs') return slug === 'index' ? '/docs/' : `/docs/${slug}/`
  const collector = collectorOf(collection)
  if (collector) {
    const page = `/docs/collectors/${collector.slug}/`
    return slug === 'index' ? page : `${page}${slug}/`
  }
  const folder = extensionCollections.includes(collection) ? 'extensions' : collection
  return slug === 'index' ? `/docs/${folder}/` : `/docs/${folder}/${slug}/`
}

/** The collection of an extension language's page, by its slug: the section's home page, or a plug-in's reference */
export async function extensionCollectionOf(slug: string): Promise<DocCollection | undefined> {
  for (const collection of extensionCollections) {
    if ((await site.params(collection)).some((page) => page.slug === slug)) return collection
  }
  return undefined
}

const orderOf = (fields: Record<string, unknown>): number =>
  typeof fields.order === 'number' ? fields.order : Number.MAX_SAFE_INTEGER

/** The published docs pages in reading order: each group in turn, its pages by `order`, then title */
export async function docLinks(): Promise<DocLink[]> {
  const links: DocLink[] = []
  for (const collection of docCollections) {
    for (const doc of await site.loader.listPublishedSummaries(collection)) {
      links.push({
        collection,
        slug: doc.slug,
        title: String(doc.fields.title),
        href: docHref(collection, doc.slug),
        group: groupOf(collection),
        order: orderOf(doc.fields),
        ...(typeof doc.fields.description === 'string' ? { description: doc.fields.description } : {}),
      })
    }
  }
  const order = [...new Set(links.map((link) => link.group))]
  return order.flatMap((group) =>
    links
      .filter((link) => link.group === group)
      .sort((a, b) => a.order - b.order || a.title.localeCompare(b.title)),
  )
}
