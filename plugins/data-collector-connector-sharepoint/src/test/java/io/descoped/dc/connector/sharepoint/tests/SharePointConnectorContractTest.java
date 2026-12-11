package io.descoped.dc.connector.sharepoint.tests;

import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.connector.sharepoint.simulator.GraphTenant;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.connector.ConnectorContract;

import java.util.List;
import java.util.Map;

/**
 * The contract of a connector's run, held by {@code sharepoint 1} over a simulated tenant whose Graph is the case's
 * source and whose file host is another origin, which dc's redirects reach.
 */
class SharePointConnectorContractTest extends ConnectorContract {

    static final String FILES = "https://contoso.sharepoint.com";

    private GraphTenant tenant;

    @Override
    protected ConnectorProvider provider() {
        return SharePoint.connector();
    }

    @Override
    protected String text() {
        return """
                specification SHAREPOINT "Everything the app can read in SharePoint" {
                  uses api 1, sharepoint 1
                  topic "sharepoint"
                  source "https://source.test/v1.0"

                  sharepoint contoso {
                    sites all
                    files up to 1 MB
                    versions all
                  }
                }
                """;
    }

    @Override
    protected void layOut() {
        tenant = new GraphTenant(SpecificationCase.ORIGIN + "/v1.0", FILES).pageSize(2);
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
    }

    @Override
    protected ScriptedSource.Answer answer(ScriptedSource.Received request) {
        return tenant.answer(request);
    }

    @Override
    protected Map<String, String> answerHeaders(ScriptedSource.Received request) {
        return tenant.headers(request);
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
    }
}
