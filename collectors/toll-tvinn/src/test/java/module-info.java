/**
 * The tests of the collector of Tolletaten's Tvinn clearance feed, a module of their own with no main code: they run
 * the collector's specifications with dc through the test kit alone, against a feed simulated in the shape the
 * specifications expect and the simulated Maskinporten.
 */
open module io.descoped.dc.collectors.tolltvinn.tests {

    requires io.descoped.dc.testkit;
    requires io.descoped.dc.simulator.maskinporten;
    // the simulator's own test asks it with the JDK's client
    requires java.net.http;
}
