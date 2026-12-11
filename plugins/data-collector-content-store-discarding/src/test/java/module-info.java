/**
 * The tests of the content store {@code discarding}, a module of their own beside it: they open the store by its name,
 * as dc does, since the module exports nothing, and read dc through the test kit alone.
 */
open module io.descoped.dc.content.discarding.tests {

    requires io.descoped.dc.testkit.base;
}
