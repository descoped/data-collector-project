import type { Metadata } from 'next'
import { DocPage, docMetadata } from '../../../components/doc-page'

// docs/language/README.md: the home page of the specification language
export function generateMetadata(): Promise<Metadata> {
  return docMetadata('language', 'index')
}

export default function Language(): Promise<React.ReactElement> {
  return DocPage({ collection: 'language', slug: 'index' })
}
