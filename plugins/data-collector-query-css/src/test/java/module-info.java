/**
 * The tests of the query language {@code css}, a module of their own beside it: they reach the language as dc does,
 * through the module's {@code provides}, since it exports nothing, and read dc through the test kit alone.
 */
open module io.descoped.dc.query.css.tests {

    requires io.descoped.dc.testkit.base;
    requires org.jsoup;
}
