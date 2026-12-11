package io.descoped.dc.query.css.tests;

import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.testkit.plugin.PluginCheck;

/*
 * The plug-in under test, found as dc finds it: the provider of the service that its module gives. The module
 * exports nothing, so its tests reach it through its provides alone, and a module that does not say it provides it
 * fails them.
 */
final class Css {

    private Css() {
    }

    static QueryLanguage language() {
        return PluginCheck.provider(QueryLanguage.class, "io.descoped.dc.query.css");
    }
}
