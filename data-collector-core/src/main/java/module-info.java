/**
 * The engine of the Data Collector: the worker, the compile of the model of a specification, the engine that runs it,
 * the rules of its values and the functions deployments give, the fetchers they give beside http, the query languages
 * jq, XPath and regex, the HTTP client, client certificates and metrics. A plug-in needs none of it: it is built on
 * the plug-in API, io.descoped.dc.api.
 * <p>
 * An application that embeds dc reads the text of a specification with {@code io.descoped.dc.dsl.model}, in the language
 * dc has ({@code SpecificationCheck.language()}, a type of {@code io.descoped.dc.dsl}), and checks,
 * runs and dry-runs it with this module's two exported packages, the embedding API (see {@code docs/developer/embedding.md}):
 * {@code io.descoped.dc.core.executor} and {@code io.descoped.dc.core.certificate}. Both are stable: from the first
 * SDK release a minor version only adds to them, and no signature of theirs has a type of another library but the
 * language of {@code io.descoped.dc.dsl}, which this module requires transitively. Every other
 * export is for dc's server alone.
 */
// module: the qualified exports and opens name dc's modules that are built after this one
@SuppressWarnings("module")
module io.descoped.dc.core {
    requires transitive io.descoped.dc.api;
    // the tables of the language: its features, words and codes; SpecificationCheck.language() gives its Language
    requires transitive io.descoped.dc.dsl;
    // the feature of the language each provider gives (ProvidedFeatures)
    requires io.descoped.dc.dsl.model;
    requires io.descoped.service.provider.api;
    requires io.descoped.safe;
    requires io.descoped.secrets.api;

    requires java.logging;
    requires java.net.http;
    requires java.xml;

    requires methanol;

    requires org.slf4j;
    requires jul.to.slf4j;

    // the health resources give their state as JSON nodes
    requires com.fasterxml.jackson.databind;
    requires com.fasterxml.jackson.annotation;

    requires org.bouncycastle.pkix;
    requires org.bouncycastle.provider;
    requires net.thisptr.jackson.jq;

    requires com.nimbusds.jose.jwt;

    // a crawl reads the links of an HTML page with jsoup's stream parser
    requires org.jsoup;

    requires io.prometheus.metrics.core;

    provides io.descoped.dc.api.observer.EngineObserver with io.descoped.dc.core.metrics.PrometheusEngineObserver;
    provides io.descoped.dc.api.query.QueryLanguage with io.descoped.dc.core.query.JqLanguage,
            io.descoped.dc.core.query.XPathLanguage, io.descoped.dc.core.query.RegexLanguage;

    // for the tests, compiled into these packages (patch mode): the test server makes their controllers and services,
    // and surefire opens only the packages of the tests it selects. Opened, never exported: no application compiles
    // against them
    opens io.descoped.dc.core;
    // controller and service hold only the tests' class CircumventIllegalModulePackage: anything real put there
    // would be open to every module by reflection
    opens io.descoped.dc.core.controller;
    opens io.descoped.dc.core.server;
    opens io.descoped.dc.core.service;

    // stable: the embedding API
    exports io.descoped.dc.core.certificate;
    exports io.descoped.dc.core.executor;

    // not part of the embedding API: dc's server only
    exports io.descoped.dc.core.health to io.descoped.dc.server;
    exports io.descoped.dc.core.http to io.descoped.dc.server;
    exports io.descoped.dc.core.language to io.descoped.dc.server;
    exports io.descoped.dc.core.observer to io.descoped.dc.server;
    exports io.descoped.dc.core.security to io.descoped.dc.server;
    exports io.descoped.dc.core.util to io.descoped.dc.server;

    // the application makes the health resources it finds, and Jackson writes what they give
    opens io.descoped.dc.core.health to io.descoped.dc.application, com.fasterxml.jackson.databind;
}
