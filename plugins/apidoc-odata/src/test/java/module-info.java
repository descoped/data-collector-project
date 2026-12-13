/**
 * The tests of the reader {@code odata}, a module of their own beside it: they reach the reader as dc does, through the
 * module's {@code provides}, since it exports nothing, draft with dc and run a draft through the test kit alone, and
 * answer for a made-up OData service and its issuer on the kit's hosts.
 */
open module io.descoped.dc.apidoc.odata.tests {

    requires io.descoped.dc.testkit;
}
