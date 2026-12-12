/**
 * A simulator of HelseID's shape of an OAuth issuer, written from its public documentation, for the tests of dc and of
 * collectors that log in there. It builds on the test kit's base alone.
 */
module io.descoped.dc.simulator.helseid {

    requires transitive io.descoped.dc.testkit.base;

    exports io.descoped.dc.simulator.helseid;
}
