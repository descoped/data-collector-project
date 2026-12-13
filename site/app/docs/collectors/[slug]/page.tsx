import type { Metadata } from 'next'
import { notFound } from 'next/navigation'
import { DocPage, docMetadata } from '../../../../components/doc-page'
import { collectors } from '../../../../collectors'
import { collectorCollectionOf } from '../../../../lib/krantho'

// One page for each collector of collectors/, its README.md, at the name of its folder; any other address is not found
export const dynamicParams = false

export function generateStaticParams(): { slug: string }[] {
  return collectors().map((collector) => ({ slug: collector.slug }))
}

interface Props {
  params: Promise<{ slug: string }>
}

async function collectionOf(props: Props): Promise<string> {
  const collection = collectorCollectionOf((await props.params).slug)
  if (!collection) notFound()
  return collection
}

export async function generateMetadata(props: Props): Promise<Metadata> {
  return docMetadata(await collectionOf(props), 'index')
}

export default async function Collector(props: Props): Promise<React.ReactElement> {
  return DocPage({ collection: await collectionOf(props), slug: 'index' })
}
