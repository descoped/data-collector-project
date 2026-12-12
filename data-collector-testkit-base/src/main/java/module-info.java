/**
 * The part of dc's test kit that runs no specification: the simulated sources and their host, the contracts each kind
 * of plug-in passes, the documents of a plug-in's feature, golden files, the captured log and the heap canary. It
 * reads the plug-in API and the language alone, never dc's engine. Not open: only the package of the contracts
 * is, since JUnit reaches their tests by reflection; nothing else of the kit is reached by reflection.
 */
module io.descoped.dc.testkit.base {

    requires transitive io.descoped.dc.api;
    requires transitive org.junit.jupiter.api;
    requires io.descoped.dc.dsl;
    requires io.descoped.dc.dsl.model;
    requires com.fasterxml.jackson.databind;
    requires org.slf4j;
    requires org.apache.logging.log4j;
    requires org.apache.logging.log4j.core;
    // the certificates of a test's keys (TestKey) and of the OAuth issuer's TLS endpoint, which the JDK cannot make,
    // and the JOSE of the OAuth issuer (OAuthIssuer); no type of either is in the kit's signatures
    requires com.nimbusds.jose.jwt;
    requires org.bouncycastle.pkix;
    requires org.bouncycastle.provider;
    requires java.logging;
    requires java.xml;
    requires java.management;
    requires jdk.management;

    exports io.descoped.dc.testkit.content;
    exports io.descoped.dc.testkit.contract;
    // JUnit calls the tests a contract declares, by reflection
    opens io.descoped.dc.testkit.contract;
    exports io.descoped.dc.testkit.golden;
    exports io.descoped.dc.testkit.heap;
    exports io.descoped.dc.testkit.key;
    exports io.descoped.dc.testkit.language;
    exports io.descoped.dc.testkit.log;
    exports io.descoped.dc.testkit.plugin;
    exports io.descoped.dc.testkit.simulator;
    exports io.descoped.dc.testkit.stream;
    // not exported: io.descoped.dc.testkit.http, the kit's own HTTP/1.1 server on loopback, which the host of
    // simulated sources and the site of the fetchers' contract are built on
}
