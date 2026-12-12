/**
 * dc's test kit: a specification run with dc against a scripted source or a plug-in's own simulator, and what a caller
 * of dc sees of the run (the stream, the requests the source got, how the run ended), the contracts of a connector and
 * of a reader of API documents, and the drafts of specifications from API documents. It reads dc's engine through its
 * embedding API alone, and gives no class of it in a signature. Not open: only the packages of the contracts are,
 * since JUnit reaches their tests by reflection.
 * <p>
 * This descriptor is in a source folder of its own, {@code src/main/module}: data-collector-core's tests compile the
 * kit's sources ({@code src/main/java}) into their own module, and so must not see it.
 */
module io.descoped.dc.testkit {

    requires transitive io.descoped.dc.api;
    requires transitive io.descoped.dc.testkit.base;
    requires transitive org.junit.jupiter.api;
    // the engine that runs a case; no type of it is in the kit's signatures (TestKitApiTest), so a plug-in's tests do
    // not read it
    requires io.descoped.dc.core;
    requires io.descoped.dc.dsl;
    requires io.descoped.dc.dsl.model;
    requires com.fasterxml.jackson.databind;
    requires org.slf4j;

    exports io.descoped.dc.testkit;
    exports io.descoped.dc.testkit.connector;
    exports io.descoped.dc.testkit.draft;
    // JUnit calls the tests a connector's contract declares, by reflection
    opens io.descoped.dc.testkit.connector;
    // JUnit calls the tests the contract of a reader of API documents declares, by reflection
    opens io.descoped.dc.testkit.draft;
}
