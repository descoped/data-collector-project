/**
 * The plug-in API of the Data Collector: the service interfaces a plug-in implements (processors, functions, signers of
 * requests, fetchers, query languages, content stores, stores of host state, engine observers, health resources) and
 * the plain values they take and give, among them the model of a specification. Each of these packages is stable:
 * from the first SDK release a minor version only adds to it. The checks of a model ({@code plan}) are exported for
 * tools and are not stable. No type of another library is in an exported signature, so a plug-in needs this module
 * and its own libraries only (see {@code docs/sdk.md}).
 */
module io.descoped.dc.api {
    // used inside this module only: no exported signature has a type of them
    requires org.slf4j;
    requires com.fasterxml.jackson.databind;
    requires com.fasterxml.jackson.annotation;

    uses io.descoped.dc.api.ProcessorProvider;
    // the providers of a content store (content.stream.connector) and of a store of host state
    // (data.collector.limits.store) resolve on the module path without being required
    uses io.descoped.dc.api.content.ContentStoreInitializer;
    uses io.descoped.dc.api.limits.HostStateStoreInitializer;

    // stable: the plug-in API
    exports io.descoped.dc.api;
    exports io.descoped.dc.api.content;
    exports io.descoped.dc.api.error;
    exports io.descoped.dc.api.fetch;
    exports io.descoped.dc.api.function;
    exports io.descoped.dc.api.health;
    exports io.descoped.dc.api.ids;
    exports io.descoped.dc.api.limits;
    exports io.descoped.dc.api.model;
    exports io.descoped.dc.api.observer;
    exports io.descoped.dc.api.query;
    exports io.descoped.dc.api.signing;

    // not stable: for tools
    exports io.descoped.dc.api.plan;
}
