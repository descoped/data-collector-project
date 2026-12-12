package io.descoped.dc.connector.sharepoint.tests;

/**
 * The codes of the connector's diagnostics and of its walk's failures and restarts, as a text and a log give them:
 * what a caller of the connector sees, which the tests hold.
 */
final class Codes {

    static final String NOT_A_SITE = "sharepoint.not-a-site";
    static final String SITE_TWICE = "sharepoint.site-twice";
    static final String OUT_OF_RANGE = "sharepoint.out-of-range";
    static final String RESYNC = "sharepoint.resync";
    static final String REREAD = "sharepoint.reread";
    static final String LINKS_UNUSED = "sharepoint.links-unused";
    static final String SITES_ALL_REFUSED = "sharepoint.sites-all-refused";
    static final String SITE_NOT_FOUND = "sharepoint.site-not-found";
    static final String NO_LINK = "sharepoint.no-link";
    static final String REFUSED = "sharepoint.refused";
    static final String SITE_PERMISSIONS_LOGIN = "sharepoint.site-permissions-login";
    static final String NOT_JSON = "sharepoint.not-json";

    private Codes() {
    }
}
