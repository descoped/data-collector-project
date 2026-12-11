package org.example.dc.lines.tests;

import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.testkit.plugin.PluginCheck;

/*
 * The plug-in under test, found as dc finds it: the provider of the service that its module gives. The module
 * exports nothing, so its tests reach it through its provides alone, and a module that does not say it provides it
 * fails them.
 */
final class Lines {

    private Lines() {
    }

    static QueryLanguage language() {
        return PluginCheck.provider(QueryLanguage.class, "org.example.dc.lines");
    }
}
