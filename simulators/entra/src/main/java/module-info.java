/**
 * A simulator of Microsoft Entra ID's login of a tenant, written from Microsoft's public documentation, for the tests
 * of dc, of the SharePoint connector and of collectors that log in there. It builds on the test kit's base alone.
 */
module io.descoped.dc.simulator.entra {

    requires transitive io.descoped.dc.testkit.base;

    exports io.descoped.dc.simulator.entra;
}
