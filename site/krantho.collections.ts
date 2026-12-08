import { join } from 'node:path'
import { defineCollection, defineDocumentArchetype } from '@krantho/schema'
import { z } from 'zod'

// The documentation is the markdown in the repository's docs/ folder, the same files GitHub shows. A collection reads
// one folder, so each folder of docs/ is a collection of its own: docs/ itself (README.md is the documentation's home
// page, glossary.md the glossary), docs/user/, docs/language/ (README.md its home page) and docs/developer/. Each path
// ends in a slash: every page is a folder in the static output.
const fields = z.object({
  title: z.string(),
  description: z.string(),
  order: z.number().describe("The page's place in the sidebar").optional(),
  section: z.string().describe("The group of the sidebar the page is indented under, in its folder's group").optional(),
})

const docsCollection = (name: string, folder: string, path: string, indexFile?: string) =>
  defineCollection({
    name,
    source: 'filesystem',
    directory: join(process.cwd(), '..', 'docs', folder),
    ...(indexFile ? { indexFile } : {}),
    path,
    archetype: defineDocumentArchetype({ id: `site/${name}`, label: name, fields }),
  })

const docs = docsCollection('docs', '', '/docs/:slug/', 'README.md')
const user = docsCollection('user', 'user', '/docs/user/:slug/')
const language = docsCollection('language', 'language', '/docs/language/:slug/', 'README.md')
const developer = docsCollection('developer', 'developer', '/docs/developer/:slug/')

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
    'The problem',
    'How Data Collector solves it',
    'Checked before anything is sent',
    'Every entry once, in order, after any stop',
    'Gentle with every host',
    'APIs, web sites and logins',
    'Secrets go only where you send them',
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

export const collections = { docs, user, language, developer, landing }
