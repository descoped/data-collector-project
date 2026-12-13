/**
 * The plug-in API of the Data Collector: the service interfaces a plug-in implements (processors, functions, signers of
 * requests, fetchers, connectors with their words, query languages, content stores, stores of host state, engine observers, health resources,
 * readers of API documents) and
 * the plain values they take and give, among them the model of a specification and the checks of a model with their
 * diagnostics ({@code plan}). Each of these packages is stable:
 * from the first SDK release a minor version only adds to it. No type of another library is in an exported signature, so a plug-in needs this module
 * and its own libraries only (see {@code docs/developer/sdk.md}); the module reads the rules of the content stream, the
 * names of a topic and the limits of a publish, from rawdata-client ({@code io.descoped.rawdata.api}), which it requires
 * and never shows in a signature.
 */
// module: the qualified export names dc's modules that are built after this one
@SuppressWarnings("module")
module io.descoped.dc.api {
    // used inside this module only: no exported signature has a type of them
    requires org.slf4j;
    requires com.fasterxml.jackson.databind;
    // the rules of the content stream (topic names, the limits of a publish) are rawdata-client's, in no exported signature
    requires io.descoped.rawdata.api;

    // every service of the plug-in API, which dc loads in one place (io.descoped.dc.api.internal.Providers): a provider
    // module on the module path resolves without being required
    uses io.descoped.dc.api.ProcessorProvider;
    uses io.descoped.dc.api.connector.ConnectorProvider;
    uses io.descoped.dc.api.content.ContentStoreProvider;
    uses io.descoped.dc.api.draft.ApiDocumentReader;
    uses io.descoped.dc.api.fetch.FetcherProvider;
    uses io.descoped.dc.api.function.FunctionProvider;
    uses io.descoped.dc.api.limits.HostStateStoreProvider;
    uses io.descoped.dc.api.observer.EngineObserver;
    uses io.descoped.dc.api.query.QueryLanguage;
    uses io.descoped.dc.api.signing.SignerProvider;

    // not part of the plug-in API: dc's own modules only; the model's shared helpers (io.descoped.dc.api.model.core) are
    // not exported at all
    exports io.descoped.dc.api.internal to io.descoped.dc.core, io.descoped.dc.server, io.descoped.dc.testkit.base;

    // stable: the plug-in API
    exports io.descoped.dc.api;
    exports io.descoped.dc.api.configuration;
    exports io.descoped.dc.api.connector;
    exports io.descoped.dc.api.content;
    exports io.descoped.dc.api.draft;
    exports io.descoped.dc.api.error;
    exports io.descoped.dc.api.fetch;
    exports io.descoped.dc.api.function;
    exports io.descoped.dc.api.grammar;
    exports io.descoped.dc.api.health;
    exports io.descoped.dc.api.ids;
    exports io.descoped.dc.api.limits;
    exports io.descoped.dc.api.model;
    exports io.descoped.dc.api.model.api;
    exports io.descoped.dc.api.model.auth;
    exports io.descoped.dc.api.model.connector;
    exports io.descoped.dc.api.model.crawl;
    exports io.descoped.dc.api.model.journey;
    exports io.descoped.dc.api.observer;
    exports io.descoped.dc.api.plan;
    exports io.descoped.dc.api.query;
    exports io.descoped.dc.api.signing;
}
