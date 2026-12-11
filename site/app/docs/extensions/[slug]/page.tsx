import type { Metadata } from 'next'
import { notFound } from 'next/navigation'
import { DocPage, docMetadata } from '../../../../components/doc-page'
import { extensionCollectionOf, extensionCollections, site } from '../../../../lib/krantho'

// One page for the reference of each plug-in of plugins/, which it keeps in its module's docs/, and for any other file
// of docs/extensions but README.md, the section's home page (/docs/extensions/); any other address is not found
export const dynamicParams = false

export async function generateStaticParams(): Promise<{ slug: string }[]> {
  const pages: { slug: string }[] = []
  for (const collection of extensionCollections) {
    pages.push(...(await site.params(collection)).filter((page) => page.slug !== 'index'))
  }
  return pages
}

interface Props {
  params: Promise<{ slug: string }>
}

async function collectionOf(props: Props): Promise<{ collection: string; slug: string }> {
  const { slug } = await props.params
  const collection = await extensionCollectionOf(slug)
  if (!collection) notFound()
  return { collection, slug }
}

export async function generateMetadata(props: Props): Promise<Metadata> {
  const { collection, slug } = await collectionOf(props)
  return docMetadata(collection, slug)
}

export default async function Doc(props: Props): Promise<React.ReactElement> {
  return DocPage(await collectionOf(props))
}
