/**
 * dc's test kit: a specification run with dc against a scripted source or a plug-in's own simulator, and what a caller
 * of dc sees of the run (the stream, the requests the source got, how the run ended), and the contracts of a
 * connector. It reads dc's engine through its embedding API alone, and gives no class of it in a signature. Open,
 * since JUnit reaches the tests of its contracts by reflection.
 * <p>
 * This descriptor is in a source folder of its own, {@code src/main/module}: data-collector-core's tests compile the
 * kit's sources ({@code src/main/java}) into their own module, and so must not see it.
 */
open module io.descoped.dc.testkit {

    requires transitive io.descoped.dc.api;
    requires transitive io.descoped.dc.testkit.base;
    requires transitive org.junit.jupiter.api;
    // its signatures give the worker, its builder and status, and the dry run of the embedding API (executor)
    requires transitive io.descoped.dc.core;
    requires io.descoped.dc.dsl;
    requires io.descoped.dc.dsl.model;
    requires com.fasterxml.jackson.databind;
    requires org.slf4j;

    exports io.descoped.dc.testkit;
    exports io.descoped.dc.testkit.connector;
}
