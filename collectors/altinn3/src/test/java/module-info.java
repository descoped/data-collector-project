/**
 * The tests of the collector of Altinn 3 storage, a module of their own with no main code: they run the collector's
 * specification with dc through the test kit alone, against the Altinn 3 platform simulated from its public
 * documentation and the simulated Maskinporten. Its name is the one module name of a collector without its folder's
 * word, altinn3, which its packages carry: javac's lint refuses a component of a module name that ends in a digit.
 */
open module io.descoped.dc.collectors.altinn.tests {

    requires io.descoped.dc.testkit;
    requires io.descoped.dc.simulator.maskinporten;
    // the simulator's own test asks it with the JDK's client
    requires java.net.http;
}
