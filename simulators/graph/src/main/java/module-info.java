/**
 * A simulator of a SharePoint Online tenant as Microsoft Graph and SharePoint's REST API show it, written from
 * Microsoft's public documentation, for the tests of the SharePoint connector and of collectors that read Graph. It
 * builds on the test kit's base alone.
 */
module io.descoped.dc.simulator.graph {

    requires transitive io.descoped.dc.testkit.base;
    requires com.fasterxml.jackson.databind;

    exports io.descoped.dc.simulator.graph;
}
