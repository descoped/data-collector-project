/**
 * The tests of the reader {@code openapi}, a module of their own beside it: they reach the reader as dc does, through
 * the module's {@code provides}, since it exports nothing, draft with dc and run a draft through the test kit alone,
 * and answer for a made-up help desk and its issuer on the kit's hosts.
 */
open module io.descoped.dc.apidoc.openapi.tests {

    requires io.descoped.dc.testkit;
}
