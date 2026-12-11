/**
 * The content store provider {@code discarding}, the engine's default: it keeps the last published position in
 * memory and drops the content. The module exports nothing: dc finds the store by its name among the providers of
 * {@link io.descoped.dc.api.content.ContentStoreInitializer}.
 */
module io.descoped.dc.content.discarding {

    requires io.descoped.dc.api;

    provides io.descoped.dc.api.content.ContentStoreInitializer with io.descoped.dc.content.provider.discarding.DiscardingContentStoreInitializer;
}
