import type { Metadata } from 'next'
import { DocPage, docMetadata } from '../../../components/doc-page'

// collectors/README.md: the home page of the collectors, whose catalogue links to each collector's page
export function generateMetadata(): Promise<Metadata> {
  return docMetadata('collectors', 'index')
}

export default function Collectors(): Promise<React.ReactElement> {
  return DocPage({ collection: 'collectors', slug: 'index' })
}
