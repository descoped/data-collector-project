/**
 * The content store provider {@code discarding}, the engine's default: it keeps the last published position in
 * memory and drops the content. The module exports nothing: dc finds the store by its name among the providers of
 * {@link io.descoped.dc.api.content.ContentStoreProvider}.
 */
module io.descoped.dc.content.discarding {

    requires io.descoped.dc.api;
    // the store behaves as the rawdata store does, so its topic names and limits are the client's
    requires io.descoped.rawdata.api;

    provides io.descoped.dc.api.content.ContentStoreProvider with io.descoped.dc.content.discarding.DiscardingContentStoreProvider;
}
