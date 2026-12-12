/**
 * The query language {@code css}: CSS selectors for HTML, with jsoup. The module exports nothing: the engine finds the
 * language by its name among the providers of {@link io.descoped.dc.api.query.QueryLanguage}.
 */
module io.descoped.dc.query.css {

    requires io.descoped.dc.api;
    requires org.jsoup;

    provides io.descoped.dc.api.query.QueryLanguage with io.descoped.dc.query.css.CssLanguage;
}
