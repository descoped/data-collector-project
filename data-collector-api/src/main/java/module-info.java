/**
 * The contracts of the Data Collector: the model of a specification and its checks, and the service interfaces of the
 * engine: HTTP, content stores, processors, health, the engine observers, the functions, the signers of requests and
 * the fetchers a deployment gives specifications, the query languages, and the store of what the host limiter keeps
 * of each host.
 */
module io.descoped.dc.api {
    // Types of these modules appear in this module's exported API.
    requires transitive io.descoped.service.provider.api;
    requires transitive com.fasterxml.jackson.databind;

    requires org.slf4j;
    requires com.fasterxml.jackson.annotation;

    uses io.descoped.dc.api.ProcessorProvider;
    uses io.descoped.dc.api.http.Client.Builder;
    uses io.descoped.dc.api.http.Request.Builder;
    uses io.descoped.dc.api.http.Response.Builder;
    // a provider of a store of host state (data.collector.limits.store) resolves on the module path without being
    // required
    uses io.descoped.dc.api.limits.HostStateStoreInitializer;

    exports io.descoped.dc.api;
    exports io.descoped.dc.api.health;
    exports io.descoped.dc.api.model;
    exports io.descoped.dc.api.observer;
    exports io.descoped.dc.api.plan;
    exports io.descoped.dc.api.function;
    exports io.descoped.dc.api.signing;
    exports io.descoped.dc.api.fetch;
    exports io.descoped.dc.api.query;
    exports io.descoped.dc.api.content;
    exports io.descoped.dc.api.handler;
    exports io.descoped.dc.api.http;
    exports io.descoped.dc.api.ids;
    exports io.descoped.dc.api.limits;
    exports io.descoped.dc.api.error;
    exports io.descoped.dc.api.security;
    exports io.descoped.dc.api.services;
    exports io.descoped.dc.api.util;
}
