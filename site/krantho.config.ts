import { defineKranthoConfig } from '@krantho/config'
import { extensions } from './extensions'

const description =
  'A server that runs specifications, short texts that say how to page through an API or crawl a web site, and stores each entry it collects in a topic, in the order of the source and once.'

/**
 * The site of Data Collector: a landing page and the documentation. The documentation pages are the markdown files in
 * ../docs, the same files GitHub shows in the repository, and the reference each plug-in of ../plugins keeps in its
 * module's docs/. The site is served at the root of its own domain,
 * https://dc.descoped.io, which every page's canonical link, the sitemap, robots.txt and llms.txt name, so every build
 * is for that address (KRANTHO_SITE_BASE_URL overrides it); `pnpm dev` still serves it on localhost.
 */
export default defineKranthoConfig({
  site: {
    domain: 'dc.descoped.io',
    name: 'Data Collector',
    description,
    language: 'en',
    baseUrl: 'https://dc.descoped.io',
  },
  // The folder whose git history dates each page
  paths: { contentDir: '../docs' },
  // The markdown files are the content: no database, every page written at build
  persistence: { provider: 'filesystem' },
  cache: { pages: 'none' },
  // The docs hold names such as @Disabled and @{argLine}: no @field substitution
  content: { atNotation: false },
  // The structured data each page carries
  seo: {
    identity: 'SoftwareApplication',
    // What the site is about, with only what the repository says; on every page's graph. No softwareVersion until
    // the first release of dc is out.
    site: {
      entities: [
        {
          '@type': 'SoftwareApplication',
          properties: {
            name: 'Data Collector',
            description,
            applicationCategory: 'DeveloperApplication',
            license: 'https://www.apache.org/licenses/LICENSE-2.0',
            author: { '@type': 'Organization', name: 'Descoped', url: 'https://github.com/descoped' },
          },
        },
      ],
    },
    collections: {
      docs: ['TechArticle'],
      user: ['TechArticle'],
      language: ['TechArticle'],
      extensions: ['TechArticle'],
      ...Object.fromEntries(extensions().map((extension) => [extension.name, ['TechArticle']])),
      developer: ['TechArticle'],
    },
  },
})
