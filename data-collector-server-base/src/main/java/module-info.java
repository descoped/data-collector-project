/**
 * The data collector application on Undertow: service discovery, routing, CORS, health and Prometheus metrics.
 */
module io.descoped.dc.server.base {

    requires transitive io.descoped.dynamic.config;
    requires transitive io.descoped.dc.api;

    requires io.descoped.secrets.api;
    requires io.descoped.service.provider.api;
    requires io.descoped.safe;
    requires org.slf4j;
    requires io.github.classgraph;
    requires com.fasterxml.jackson.databind;

    requires transitive undertow.core;
    requires io.prometheus.metrics.core;
    requires io.prometheus.metrics.model;
    requires io.prometheus.writer.text;
    requires io.prometheus.metrics.instrumentation.jvm;

    uses io.descoped.dc.server.base.spi.Authenticator;
    provides io.descoped.dc.server.base.spi.Authenticator
            with io.descoped.dc.server.base.security.BearerTokenAuthenticator;

    opens io.descoped.dc.server.base.health to com.fasterxml.jackson.databind;

    exports io.descoped.dc.server.base.spi;
    exports io.descoped.dc.server.base.security;
    exports io.descoped.dc.server.base;
    exports io.descoped.dc.server.base.controller;
    exports io.descoped.dc.server.base.health;
}
