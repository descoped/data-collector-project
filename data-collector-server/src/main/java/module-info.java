/**
 * The data collector server: tasks; the check, the dry run, the formatting and the drafting of specifications, and the
 * specifications it stores; the content of topics; the features of the language it has, the state of the host limiter,
 * integrity checks of topics, and their recovery.
 */
module io.descoped.dc.server {

    // lmdbjava is an automatic module and uses sun.misc.Unsafe: it cannot require the module itself
    requires jdk.unsupported;

    requires transitive io.descoped.dynamic.config;
    requires transitive io.descoped.dc.api;
    requires transitive io.descoped.dc.core;
    requires io.descoped.dc.dsl;
    requires io.descoped.dc.dsl.model;
    requires transitive io.descoped.dc.server.base;
    // The content store provider `rawdata` and the rawdata and secrets providers are on the module path without being
    // required: the API modules declare `uses` (io.descoped.dc.api of ContentStoreProvider), so they resolve.

    requires org.slf4j;
    requires transitive com.fasterxml.jackson.databind; // in exported signatures (LimitsController, JsonArrayWriter)
    requires org.apache.tika.core;

    requires transitive undertow.core;
    // the connection under Undertow, on which limits.Clients sees a client that closed it
    requires xnio.api;

    requires transitive lmdbjava;

    opens io.descoped.dc.server;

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
    exports io.descoped.dc.server.topics;
}
