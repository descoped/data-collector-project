/**
 * The tests of the collector of MOVEit Transfer, a module of their own with no main code: they run the collector's
 * specification with dc through the test kit alone, against a MOVEit Transfer server simulated from the product's
 * public REST API reference.
 */
open module io.descoped.dc.collectors.moveit.tests {

    requires io.descoped.dc.testkit;
    // the simulator's own test asks it with the JDK's client
    requires java.net.http;
}
