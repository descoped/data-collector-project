/**
 * The tests of the collector of Skatteetaten's Sirius tax return sharing, a module of their own with no main code:
 * they run the collector's specification with dc through the test kit alone, against a source simulated from the
 * event lists' OpenAPI and the archived documentation of the tax return.
 */
open module io.descoped.dc.collectors.sirius.tests {

    requires io.descoped.dc.testkit;
    // the simulator's own test asks it with the JDK's client
    requires java.net.http;
}
