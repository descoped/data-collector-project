/**
 * The tests of the collector of Microsoft Graph, a module of their own with no main code: they run the collector's
 * specification with dc through the test kit alone, against a delta simulated from Microsoft's public documentation,
 * and draft the same from Graph's metadata with dc's reader {@code odata}, which they find as dc finds it.
 */
open module io.descoped.dc.collectors.graph.tests {

    requires io.descoped.dc.testkit;
    requires io.descoped.dc.simulator.graph;
}
