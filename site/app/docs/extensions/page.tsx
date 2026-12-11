import type { Metadata } from 'next'
import Link from 'next/link'
import { DocPage, docMetadata } from '../../../components/doc-page'
import { docLinks } from '../../../lib/krantho'

// docs/extensions/README.md: the home page of the extension languages, and below it the reference of each plug-in of
// plugins/, listed from the plug-ins when the site is built, so a new plug-in's reference joins it without a change
export function generateMetadata(): Promise<Metadata> {
  return docMetadata('extensions', 'index')
}

export default async function Extensions(): Promise<React.ReactElement> {
  const references = (await docLinks()).filter(
    (link) => link.group === 'Extension languages' && link.collection !== 'extensions',
  )
  return DocPage({
    collection: 'extensions',
    slug: 'index',
    children: (
      <div className="prose">
        <h2 id="the-plug-ins-of-this-repository">The plug-ins of this repository</h2>
        <ul>
          {references.map((link) => (
            <li key={link.href}>
              <Link href={link.href}>{link.title}</Link>
              {link.description && <>: {link.description}</>}
            </li>
          ))}
        </ul>
      </div>
    ),
  })
}
