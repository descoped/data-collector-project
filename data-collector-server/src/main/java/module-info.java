/**
 * The data collector server: tasks, the check and the dry run of specifications, the features of the language it has,
 * the state of the host limiter, integrity checks of topics, and their recovery.
 */
module io.descoped.dc.server {

    // lmdbjava is an automatic module and uses sun.misc.Unsafe: it cannot require the module itself
    requires jdk.unsupported;

    requires io.descoped.service.provider.api;
    requires transitive io.descoped.dynamic.config;
    requires transitive io.descoped.dc.api;
    requires transitive io.descoped.dc.core;
    requires io.descoped.dc.dsl.model;
    requires transitive io.descoped.dc.application;
    // no class of it is used: this puts the content store provider `rawdata` in the module graph, which
    // ProviderConfigurator does not do
    requires io.descoped.dc.content.rawdata;
    requires io.descoped.rawdata.api;
    // The rawdata and secrets providers are runtime dependencies: their API modules declare `uses`, so the
    // providers resolve on the module path without being required.

    requires org.slf4j;
    requires com.fasterxml.jackson.databind;
    requires org.apache.tika.core;

    requires transitive undertow.core;

    requires transitive lmdbjava;

    opens io.descoped.dc.server;
    opens worker.config;

    opens io.descoped.dc.server.content to com.fasterxml.jackson.databind, org.apache.tika.core;
    opens io.descoped.dc.server.task to com.fasterxml.jackson.databind;
    opens io.descoped.dc.server.integrity to com.fasterxml.jackson.databind;
    opens io.descoped.dc.server.recovery to com.fasterxml.jackson.databind;

    exports io.descoped.dc.server;
    exports io.descoped.dc.server.content;
    exports io.descoped.dc.server.db;
    exports io.descoped.dc.server.integrity;
    exports io.descoped.dc.server.language;
    exports io.descoped.dc.server.limits;
    exports io.descoped.dc.server.recovery;
    exports io.descoped.dc.server.specification;
    exports io.descoped.dc.server.ssl;
    exports io.descoped.dc.server.task;
}
