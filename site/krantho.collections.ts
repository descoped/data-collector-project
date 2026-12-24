import { join } from 'node:path'
import { defineCollection, defineDocumentArchetype } from '@krantho/schema'
import { z } from 'zod'
import { collectors, collectorsDirectory } from './collectors'
import { extensions } from './extensions'

// The documentation is the markdown in the repository's docs/ folder, the same files GitHub shows. A collection reads
// one folder, so each folder of docs/ is a collection of its own: docs/ itself (README.md is the documentation's home
// page, glossary.md the glossary), docs/user/, docs/language/ (README.md its home page), docs/extensions/ (README.md
// the home page of the extension languages) and docs/developer/. The reference of each plug-in's language is in its
// module, plugins/<kind>-<name>/docs/<feature>.md, a collection of its own under /docs/extensions/ (extensions.ts).
// The collectors are the README.md of collectors/ (the home page of the section, /docs/collectors/) and of each
// collectors/<name>/, a collection of its own whose one page is /docs/collectors/<name>/ (collectors.ts). Each path
// ends in a slash: every page is a folder in the static output.
const fields = z.object({
  title: z.string(),
  description: z.string(),
  order: z.number().describe("The page's place in the sidebar").optional(),
  deprecated: z
    .boolean()
    .describe('A collector kept for reference only, shown in the group Deprecated collectors')
    .optional(),
})

const docsCollection = (name: string, directory: string, path: string, indexFile?: string) =>
  defineCollection({
    name,
    source: 'filesystem',
    directory,
    ...(indexFile ? { indexFile } : {}),
    path,
    archetype: defineDocumentArchetype({ id: `site/${name}`, label: name, fields }),
  })

const folder = (name: string): string => join(process.cwd(), '..', 'docs', name)
const docs = docsCollection('docs', folder(''), '/docs/:slug/', 'README.md')
const user = docsCollection('user', folder('user'), '/docs/user/:slug/')
const language = docsCollection('language', folder('language'), '/docs/language/:slug/', 'README.md')
const extensionsHome = docsCollection('extensions', folder('extensions'), '/docs/extensions/:slug/', 'README.md')
const developer = docsCollection('developer', folder('developer'), '/docs/developer/:slug/', 'README.md')
const plugins = Object.fromEntries(
  extensions().map((extension) =>
    [extension.name, docsCollection(extension.name, extension.directory, '/docs/extensions/:slug/')],
  ),
)
const collectorsHome = docsCollection('collectors', collectorsDirectory(), '/docs/collectors/:slug/', 'README.md')
const collectorPages = Object.fromEntries(
  collectors().map((collector) => [
    collector.name,
    docsCollection(collector.name, collector.directory, `/docs/collectors/${collector.slug}/:slug/`, 'README.md'),
  ]),
)

// The landing page, one document (home), rendered at /: its fields are the hero, and the `##` sections of its body
// the rows below it, in the order of the section contract. The `###` headings of a section are its columns. The first
// section, "A whole specification", is not a row: its code block is shown beside the hero.
const landing = defineCollection({
  name: 'landing',
  source: 'filesystem',
  directory: join(process.cwd(), 'content', 'landing'),
  path: '/',
  sections: [
    'A whole specification',
    'Four collection modes',
    'Pagination and incremental runs',
    'Every entry once, in order',
    'The raw response and its manifest',
    'Queries in jq, XPath, regex and CSS',
    'Logins by requests, OAuth and a browser',
    'Rate limits per host',
    'Secrets bound to origins',
    'Validated before a request is sent',
    'Drafts from an API document',
    'Run it as a server',
    'Build on it in Java',
    'Run it on your machine',
    'When it fits',
    'When it does not',
  ],
  archetype: defineDocumentArchetype({
    id: 'site/landing',
    label: 'Landing',
    fields: z.object({
      title: z.string(),
      description: z.string(),
      eyebrow: z.string(),
      headline: z.string(),
      subline: z.string(),
      'primary-label': z.string(),
      'primary-href': z.string(),
      'secondary-label': z.string(),
      'secondary-href': z.string(),
    }),
  }),
})

export const collections = {
  docs,
  user,
  language,
  extensions: extensionsHome,
  ...plugins,
  collectors: collectorsHome,
  ...collectorPages,
  developer,
  landing,
}
