import io.descoped.dc.api.http.Client;
import io.descoped.dc.api.http.Request;
import io.descoped.dc.api.http.Response;

/**
 * The engine of the Data Collector: the worker, the compile of the model of a specification, the engine that runs it,
 * the rules of its values and the functions deployments give, the fetchers they give beside http, the query languages
 * jq, XPath and regex, the HTTP client, client certificates and metrics.
 */
module io.descoped.dc.core {
    requires io.descoped.dynamic.config; // the tests, compiled into this module, use it
    requires io.descoped.service.provider.api;
    requires io.descoped.rawdata.api; // the tests, compiled into this module, use it
    requires transitive io.descoped.dc.api;
    requires transitive io.descoped.dc.dsl; // the tables of the language: its features, words and codes
    requires io.descoped.secrets.api;

    requires java.logging;
    requires java.net.http;

    requires methanol;

    requires org.slf4j;
    requires jul.to.slf4j;

    requires com.fasterxml.jackson.databind;
    requires com.fasterxml.jackson.annotation;

    requires transitive java.xml;

    requires org.bouncycastle.pkix;
    requires org.bouncycastle.provider;
    requires net.thisptr.jackson.jq;

    requires com.nimbusds.jose.jwt;

    requires io.prometheus.metrics.core;

    uses io.descoped.dc.api.function.FunctionProvider;
    uses io.descoped.dc.api.signing.SignerProvider;
    uses io.descoped.dc.api.fetch.FetcherProvider;
    uses io.descoped.dc.api.observer.EngineObserver;
    uses io.descoped.dc.api.query.QueryLanguage;

    provides io.descoped.dc.api.observer.EngineObserver with io.descoped.dc.core.metrics.PrometheusEngineObserver;
    provides io.descoped.dc.api.query.QueryLanguage with io.descoped.dc.core.query.JqLanguage,
            io.descoped.dc.core.query.XPathLanguage, io.descoped.dc.core.query.RegexLanguage;
    provides Client.Builder with io.descoped.dc.core.http.HttpClientDelegate.ClientBuilder;
    provides Request.Builder with io.descoped.dc.core.http.HttpRequestDelegate.RequestBuilder;
    provides Response.Builder with io.descoped.dc.core.http.HttpResponseDelegate.ResponseBuilder;

    opens io.descoped.dc.core;
    opens io.descoped.dc.core.server;

    exports io.descoped.dc.core.content;
    exports io.descoped.dc.core.executor;
    exports io.descoped.dc.core.http;
    exports io.descoped.dc.core.language;
    exports io.descoped.dc.core.health;
    exports io.descoped.dc.core.metrics;
    exports io.descoped.dc.core.observer;
    exports io.descoped.dc.core.security;
    exports io.descoped.dc.core.util;

    // the tests' controllers and services are compiled into these packages (patch mode); a
    // CircumventIllegalModulePackage in each keeps the package in the module, so that it can be exported
    exports io.descoped.dc.core.service;
    exports io.descoped.dc.core.controller;
}
