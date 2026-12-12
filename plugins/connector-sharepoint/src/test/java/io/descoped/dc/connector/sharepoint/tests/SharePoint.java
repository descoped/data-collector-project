package io.descoped.dc.connector.sharepoint.tests;

import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.testkit.plugin.PluginCheck;

/*
 * The plug-in under test, found as dc finds it: the provider of the service that its module gives. The module
 * exports nothing, so its tests reach it through its provides alone, and a module that does not say it provides it
 * fails them.
 */
final class SharePoint {

    private SharePoint() {
    }

    static ConnectorProvider connector() {
        return PluginCheck.provider(ConnectorProvider.class, "io.descoped.dc.connector.sharepoint");
    }
}
