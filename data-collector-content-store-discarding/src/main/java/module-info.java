/**
 * The content store provider {@code discarding}, the engine's default: it keeps the last published position in
 * memory and drops the content.
 */
module io.descoped.dc.content.discarding {

    requires transitive io.descoped.dc.api;

    provides io.descoped.dc.api.content.ContentStoreInitializer with io.descoped.dc.content.provider.discarding.DiscardingContentStoreInitializer;

    exports io.descoped.dc.content.provider.discarding;
}
