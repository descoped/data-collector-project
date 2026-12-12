/**
 * The tests of the connector {@code sharepoint}, a module of their own beside it: they reach the connector as dc does,
 * through the module's {@code provides}, since it exports nothing, run it with dc through the test kit alone, and run
 * it against dc's simulators of Microsoft Graph and its Entra ID login on the kit's hosts.
 */
open module io.descoped.dc.connector.sharepoint.tests {

    requires io.descoped.dc.testkit;
    requires io.descoped.dc.simulator.graph;
    requires io.descoped.dc.simulator.entra;
    requires com.fasterxml.jackson.databind;
}
