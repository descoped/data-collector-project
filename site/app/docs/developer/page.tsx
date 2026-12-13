import type { Metadata } from 'next'
import { DocPage, docMetadata } from '../../../components/doc-page'

// docs/developer/README.md: the home page of Developing with dc
export function generateMetadata(): Promise<Metadata> {
  return docMetadata('developer', 'index')
}

export default function Developer(): Promise<React.ReactElement> {
  return DocPage({ collection: 'developer', slug: 'index' })
}
