/**
 * The query language {@code lines}, a plug-in of dc on the plug-in API alone. A text names it with
 * {@code uses ... lines 1} and writes a query as {@code lines 'book '}. The module exports nothing: dc finds the
 * language by its name among the providers of {@link io.descoped.dc.api.query.QueryLanguage}.
 */
module org.example.dc.lines {

    requires io.descoped.dc.api;

    provides io.descoped.dc.api.query.QueryLanguage with org.example.dc.lines.LinesLanguage;
}
