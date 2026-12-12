/**
 * The tests of the collector of Confluence Cloud, a module of their own with no main code: they run the collector's
 * specifications with dc through the test kit alone, against Atlassian's issuer, gateway and a file host simulated
 * from Atlassian's published OpenAPI files and metadata, and draft its pages with dc's reader {@code openapi}, which
 * they find as dc finds it.
 */
open module io.descoped.dc.collectors.confluence.tests {

    requires io.descoped.dc.testkit;
    // the simulator's own test reads its answers
    requires com.fasterxml.jackson.databind;
    requires java.net.http;
}
