package io.descoped.dc.connector.sharepoint.tests;

import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.connector.sharepoint.simulator.EntraIssuer;
import io.descoped.dc.connector.sharepoint.simulator.GraphTenant;
import io.descoped.dc.connector.sharepoint.simulator.GraphTenant.Grant;
import io.descoped.dc.testkit.simulator.OAuthIssuer;
import io.descoped.dc.testkit.key.TestKey;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.connector.ConnectorContract;

import java.util.List;
import java.util.Map;

/**
 * The contract of a connector's run, held by {@code sharepoint 1} over a simulated tenant whose Graph is the case's
 * source and whose file host is another origin, which dc's redirects reach, and which is SharePoint's REST API too: the
 * text reads the role assignments of the sites, lists and list items with a login of its own, whose token is for that
 * host and no other (the contract holds that no token of it is in the stream, the page topic or a log).
 */
class SharePointConnectorContractTest extends ConnectorContract {

    static final String FILES = "https://contoso.sharepoint.com";

    private GraphTenant tenant;
    private final TestKey key = TestKey.ec();
    private EntraIssuer entra;

    @Override
    protected ConnectorProvider provider() {
        return SharePoint.connector();
    }

    @Override
    protected String text() {
        return """
                specification SHAREPOINT "Everything the app can read in SharePoint" {
                  uses api 1, auth 1, sharepoint 1
                  topic "sharepoint"
                  source "https://source.test/v1.0"

                  auth rest oauth {
                    issuer "https://login.microsoftonline.com/aaaabbbb-0000-cccc-1111-dddd2222eeee/v2.0"
                    client id "11112222-bbbb-3333-cccc-4444dddd5555"
                    client key "sharepoint-key"
                    audience token endpoint
                    grant client credentials
                    scope "https://contoso.sharepoint.com/.default"
                    for "https://contoso.sharepoint.com"
                  }

                  sharepoint contoso {
                    sites all
                    files up to 1 MB
                    versions all
                    site-permissions items with auth rest
                  }
                }
                """;
    }

    @Override
    protected void layOut() {
        entra = new EntraIssuer("aaaabbbb-0000-cccc-1111-dddd2222eeee")
                .clientKey("11112222-bbbb-3333-cccc-4444dddd5555", key.publicKey())
                .audience(OAuthIssuer.Audience.TOKEN_ENDPOINT)
                .sharePoint(FILES);
        tenant = new GraphTenant(SpecificationCase.ORIGIN + "/v1.0", FILES).pageSize(2).restPageSize(2)
                .restTokens(entra::sharePointToken);
        tenant.site("hr", "/sites/hr").subsite("hr", "hr-archive", "/sites/hr/archive")
                .personalSite("adele", "/personal/adele_contoso_com");
        tenant.drive("hr", "hr-docs", "Documents").drive("hr", "hr-policies", "Policies")
                .drive("hr-archive", "archive-docs", "Documents").drive("adele", "adele-docs", "Documents");
        tenant.file("hr-docs", "handbook.txt", "The handbook").folder("hr-docs", "forms")
                .file("hr-docs", "leave.txt", "Leave").file("hr-policies", "travel.txt", "Travel")
                .file("archive-docs", "old.txt", "Old").file("adele-docs", "notes.txt", "Notes");
        // a file Graph's delta gives again on the next page: written once, downloaded once
        tenant.again("hr-docs", "handbook.txt");
        tenant.list("hr", "hr-news", "Announcements").listItem("hr-news", "welcome", "Welcome")
                .listItem("hr-news", "party", "Summer party").listItem("hr-news", "lunch", "Lunch");
        tenant.againInList("hr-news", "welcome");
        tenant.page("hr", "Home", "<h1>Human resources</h1>").page("hr", "Benefits", "<p>Our benefits</p>")
                .page("hr", "Travel", "<p>Travel</p>");
        // who has access: the site's own groups (more of them than a page of the REST service holds), a list and
        // three of its items with role assignments of their own
        tenant.siteAccess("hr", Grant.group("HR Owners", "Full Control"), Grant.group("HR Members", "Edit"),
                Grant.user("adele", "Read"));
        tenant.listAccess("hr-news", Grant.group("HR Owners", "Full Control"), Grant.user("megan", "Contribute"),
                Grant.user("lee", "Read"));
        tenant.itemAccess("hr-news", "welcome", Grant.user("adele", "Read"))
                .itemAccess("hr-news", "party", Grant.user("lee", "Edit"), Grant.group("HR Members", "Read"));
    }

    @Override
    protected List<Login> logins() {
        return List.of(new Login("sharepoint-key", key.pem(), entra));
    }

    @Override
    protected ScriptedSource.Answer answer(ScriptedSource.Received request) {
        return tenant.answer(request);
    }

    @Override
    protected Map<String, String> answerHeaders(ScriptedSource.Received request) {
        return tenant.headers();
    }

    @Override
    protected List<String> origins() {
        return List.of(FILES);
    }

    @Override
    protected void change() {
        tenant.file("hr-docs", "handbook.txt", "The handbook, second edition").delete("hr-docs", "leave.txt")
                .file("hr-policies", "remote.txt", "Remote work").site("sales", "/sites/sales")
                .drive("sales", "sales-docs", "Documents").file("sales-docs", "deals.txt", "Deals");
        tenant.listItem("hr-news", "welcome", "Welcome, all").deleteListItem("hr-news", "party")
                .page("hr", "Benefits", "<p>Our new benefits</p>").removePage("hr", "Travel")
                .page("sales", "Deals", "<p>Deals</p>");
        // the site's groups change, a list item has its own where it had none and another inherits again, and the
        // list's are the site's again
        tenant.siteAccess("hr", Grant.group("HR Owners", "Full Control"), Grant.user("megan", "Read"));
        tenant.itemAccess("hr-news", "lunch", Grant.user("megan", "Edit")).inheritItem("hr-news", "welcome");
        tenant.inheritList("hr-news");
    }
}
