/**
 * A simulator of Maskinporten, Digdir's issuer of tokens for machines, written from Digdir's public documentation, for
 * the tests of dc and of collectors that log in there. It builds on the test kit's base alone.
 */
module io.descoped.dc.simulator.maskinporten {

    requires transitive io.descoped.dc.testkit.base;
    requires com.fasterxml.jackson.databind;

    exports io.descoped.dc.simulator.maskinporten;
}
