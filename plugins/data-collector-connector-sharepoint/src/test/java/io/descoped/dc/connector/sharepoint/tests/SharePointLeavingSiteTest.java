package io.descoped.dc.connector.sharepoint.tests;

import io.descoped.dc.connector.sharepoint.simulator.GraphTenant;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.content.RefusingContentStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A site the pass did not find is asked for by its id, and Graph's answer says whether it is gone or only no longer
 * read. The answer is decided once and kept before the first record: a run that goes on after a stop, to which Graph
 * answers the other way, writes the same kind for the site and for each of its drives and lists, however many commits
 * its leaving takes (one of 64 parts each).
 */
class SharePointLeavingSiteTest {

    static final String GRAPH = "https://graph.microsoft.com";
    static final String FILES = "https://contoso.sharepoint.com";
    static final String TOPIC = "sharepoint-leaving";
    // more than the 64 parts of a commit: the leaving of the site takes three
    static final int DRIVES = 70;
    static final int LISTS = 70;
    static final String ALL = """
            specification SHAREPOINT_LEAVING "A site that leaves" {
              uses api 1, sharepoint 1
              topic "sharepoint-leaving"
              source "https://graph.microsoft.com/v1.0"

              sharepoint contoso {
                sites all
                files up to 1 MB
              }
            }
            """;
    // the text reads one site: the other is no longer read
    static final String NARROW = ALL.replace("sites all", "sites \"https://contoso.sharepoint.com/sites/keep\"");

    private static GraphTenant tenant() {
        GraphTenant tenant = new GraphTenant(GRAPH + "/v1.0", FILES).pageSize(50);
        tenant.site("keep", "/sites/keep").drive("keep", "keep-docs", "Documents").file("keep-docs", "a.txt", "A");
        tenant.site("old", "/sites/old");
        for (int n = 0; n < DRIVES; n++) {
            tenant.drive("old", "old-d" + n, "Documents " + n);
        }
        for (int n = 0; n < LISTS; n++) {
            tenant.list("old", "old-l" + n, "List " + n);
        }
        return tenant;
    }

    private static SpecificationCase engineCase(GraphTenant tenant) {
        SpecificationCase engineCase = SpecificationCase.open().scripted(GRAPH).scripted(FILES);
        engineCase.source().script(tenant::answer);
        engineCase.source().answerHeaders(request -> tenant.headers());
        return engineCase;
    }

    private static boolean leaving(String position) {
        return position.endsWith(":gone:2") || position.endsWith(":unread:2");
    }

    // what the second pass writes of the site's leaving, in the stream's order, when nothing disturbs it: Graph
    // answers 200 for the site (unread), or 404 (gone)
    private static List<String> reference(boolean gone) throws InterruptedException {
        GraphTenant tenant = tenant();
        try (SpecificationCase engineCase = engineCase(tenant)) {
            engineCase.run(ALL).assertCompleted();
            int first = engineCase.positions(TOPIC).size();
            if (gone) {
                tenant.removeSite("old");
            }
            engineCase.run(NARROW).assertCompleted();
            List<String> second = engineCase.positions(TOPIC);
            return second.subList(first, second.size()).stream().filter(SharePointLeavingSiteTest::leaving)
                    .toList();
        }
    }

    // the second pass stopped at a record of the leaving, Graph's answer for the site turned, and the pass resumed
    private static void stoppedAt(boolean gone, String stop, List<String> expected) throws InterruptedException {
        String kind = gone ? ":gone:2" : ":unread:2";
        GraphTenant tenant = tenant();
        try (SpecificationCase engineCase = engineCase(tenant)) {
            engineCase.run(ALL).assertCompleted();
            int first = engineCase.positions(TOPIC).size();
            if (gone) {
                tenant.removeSite("old");
            }
            Ending refused = engineCase.run(NARROW, RefusingContentStore.refusingFrom(engineCase.store(), TOPIC,
                    stop));
            assertTrue(refused.isFailed(), stop);
            // Graph now answers the other way
            if (gone) {
                tenant.site("old", "/sites/old");
            } else {
                tenant.removeSite("old");
            }
            engineCase.run(NARROW).assertCompleted();
            List<String> second = engineCase.positions(TOPIC);
            List<String> written = second.subList(first, second.size()).stream()
                    .filter(SharePointLeavingSiteTest::leaving).toList();
            assertEquals(expected.size(), written.size(), "stopped at " + stop);
            assertTrue(written.stream().allMatch(position -> position.endsWith(kind)),
                    "one kind, as decided before the stop, " + kind + ", stopped at " + stop + ": " + written);
            assertEquals(expected.stream().sorted().toList(), written.stream().sorted().toList(),
                    "stopped at " + stop);
        }
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.MINUTES)
    void aSiteLeavingIsUnreadOrGoneAsGraphFirstAnsweredAlsoWhenItAnswersOtherwiseAfterAStop()
            throws InterruptedException {
        for (boolean gone : new boolean[]{false, true}) {
            List<String> expected = reference(gone);
            assertEquals(1 + DRIVES + LISTS, expected.size(), expected::toString);
            assertTrue(expected.stream().allMatch(position -> position.endsWith(gone ? ":gone:2" : ":unread:2")));
            // at the site's record, at each side of the first commit's end (64 parts) and of the second's, and at
            // the last record
            for (int at : new int[]{0, 1, 64, 65, 128, 129, expected.size() - 1}) {
                stoppedAt(gone, expected.get(at), expected);
            }
        }
    }
}
