/**
 * The tests of the plug-in, a module of their own beside it: they reach the language as dc does, through the plug-in's
 * {@code provides}, since the plug-in exports nothing, and read dc through the test kit alone, so no class of dc's
 * engine is in their reach.
 */
open module org.example.dc.lines.tests {

    requires io.descoped.dc.testkit;
}
