/**
 * The tests of the collector of Skatteetaten's Folkeregisteret, a module of their own with no main code: they run the
 * collector's specifications with dc through the test kit alone, against the register simulated from its public
 * documentation and the simulated Maskinporten.
 */
open module io.descoped.dc.collectors.freg.tests {

    requires io.descoped.dc.testkit;
    requires io.descoped.dc.simulator.maskinporten;
    // the simulator's own test asks it with the JDK's client
    requires java.net.http;
}
