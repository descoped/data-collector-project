/**
 * The connector {@code sharepoint}: the sites, drives and files of SharePoint Online, read through Microsoft Graph and
 * walked by their delta links. A plug-in on the connector interface of {@code io.descoped.dc.api.connector} alone; a
 * text names it with {@code uses sharepoint 1} and a function {@code sharepoint id { ... }}. The module exports
 * nothing: dc finds the connector by its name among the providers of
 * {@link io.descoped.dc.api.connector.ConnectorProvider}.
 */
module io.descoped.dc.connector.sharepoint {

    requires io.descoped.dc.api;
    requires com.fasterxml.jackson.databind;

    provides io.descoped.dc.api.connector.ConnectorProvider
            with io.descoped.dc.connector.sharepoint.SharePointConnector;
}
