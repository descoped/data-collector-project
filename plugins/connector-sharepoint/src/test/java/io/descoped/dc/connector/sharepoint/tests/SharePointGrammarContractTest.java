package io.descoped.dc.connector.sharepoint.tests;

import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.testkit.connector.ConnectorGrammarContract;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The contract of a connector's words, held by {@code sharepoint 1}: its documents are in the module's {@code docs},
 * its reference among them.
 */
class SharePointGrammarContractTest extends ConnectorGrammarContract {

    private static final String LOGIN = """
              auth entra oauth {
                issuer "https://login.microsoftonline.com/aaaabbbb-0000-cccc-1111-dddd2222eeee/v2.0"
                client id "me"
                client secret "sharepoint-client-secret"
                grant client credentials
                scope "https://graph.microsoft.com/.default"
              }
              auth rest oauth {
                issuer "https://login.microsoftonline.com/aaaabbbb-0000-cccc-1111-dddd2222eeee/v2.0"
                client id "me"
                client key "sharepoint-key"
                audience token endpoint
                grant client credentials
                scope "https://contoso.sharepoint.com/.default"
                for "https://contoso.sharepoint.com"
              }
            """;

    private static String text(String block, boolean login) {
        return "specification SHAREPOINT \"Read SharePoint\" {\n  uses api 1, " + (login ? "auth 1, " : "")
                + "sharepoint 1\n  topic \"sharepoint\"\n  source \"https://graph.microsoft.com/v1.0\"\n"
                + (login ? LOGIN : "") + "\n  sharepoint contoso {\n" + block + "  }\n}\n";
    }

    @Override
    protected ConnectorProvider provider() {
        return SharePoint.connector();
    }

    @Override
    protected List<String> texts() {
        return List.of(text("""
                    auth entra
                    sites all except personal
                    drives all
                    lists all
                    site-pages all
                    files up to 200 MB
                    versions all
                    permissions files
                    links keep-urls
                    site-permissions items with auth rest
                """, true), text("""
                    sites "https://contoso.sharepoint.com/sites/hr", "https://contoso.sharepoint.com/sites/sales"
                    drives Documents, "Shared Documents"
                    lists Announcements, "Team Tasks"
                    files none
                    versions latest
                    permissions libraries
                    links drop-anonymous-urls
                """, false), text("""
                    sites all
                    drives none
                    lists none
                    site-pages none
                    permissions none
                    site-permissions none
                """, false), text("""
                    auth entra
                    sites all
                    site-permissions sites with auth rest
                """, true), text("""
                    auth entra
                    sites all
                    site-permissions lists with auth rest
                """, true));
    }

    @Override
    protected Set<String> walkCodes() {
        return Set.of(Codes.RESYNC, Codes.REREAD, Codes.SITES_ALL_REFUSED, Codes.SITE_NOT_FOUND, Codes.NO_LINK, Codes.REFUSED,
                Codes.NOT_JSON);
    }

    @Override
    protected Map<String, String> refused() {
        return Map.of(Codes.NOT_A_SITE, text("""
                    sites "http://contoso.sharepoint.com/sites/hr"
                """, false), Codes.SITE_TWICE, text("""
                    sites "https://contoso.sharepoint.com/sites/hr", "https://contoso.sharepoint.com/sites/hr/"
                """, false), Codes.OUT_OF_RANGE, text("""
                    sites all
                    files up to 8193 MB
                """, false), Codes.LINKS_UNUSED, text("""
                    sites all
                    permissions none
                    links keep-urls
                """, false), Codes.SITE_PERMISSIONS_LOGIN, text("""
                    auth entra
                    sites all
                    site-permissions items
                """, true));
    }
}
