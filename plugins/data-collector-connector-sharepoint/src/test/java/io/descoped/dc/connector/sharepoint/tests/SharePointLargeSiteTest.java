package io.descoped.dc.connector.sharepoint.tests;

import io.descoped.dc.connector.sharepoint.simulator.GraphTenant;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.StreamGuarantees;
import io.descoped.dc.testkit.content.RefusingContentStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A site with far more drives and lists than a part of the walk's state could hold hashes of (64 KiB, some 700 of
 * them as one part held them): each drive and each list keeps the hash of its record in a part of its own, so the
 * site has any number. The site's 700 are walked, stopped at random places and resumed to the stream nothing
 * disturbed; a later pass writes only what changed; a drive and a list removed from it are gone, and what the text
 * stops reading is unread, never gone.
 */
class SharePointLargeSiteTest {

    static final String GRAPH = "https://graph.microsoft.com";
    static final String FILES = "https://contoso.sharepoint.com";
    static final String TOPIC = "sharepoint-large";
    // enough that the hashes of the old site part, 70 KB with the ids below, passed the 64 KiB dc allows a part; no
    // more, since each is a request, a commit and a message: a run of this size takes 1.5 s at two processors, and the
    // case bounds a run at 30 s
    static final int DRIVES = 450;
    static final int LISTS = 250;
    static final String TEXT = """
            specification SHAREPOINT_LARGE "A site of seven hundred drives and lists" {
              uses api 1, sharepoint 1
              topic "sharepoint-large"
              source "https://graph.microsoft.com/v1.0"

              sharepoint contoso {
                sites all
                files up to 1 MB
              }
            }
            """;

    private static String drive(int n) {
        // a drive's key of 49 characters makes an id of 100, longer than Graph's 66, so that fewer drives pass the
        // 64 KiB
        return ("big-d" + n + "-").concat("x".repeat(49)).substring(0, 49);
    }

    private static String list(int n) {
        return "big-l" + n;
    }

    // a site with 450 drives and 250 lists: a file in two drives, an item in three lists
    private static GraphTenant tenant() {
        GraphTenant tenant = new GraphTenant(GRAPH + "/v1.0", FILES).pageSize(50);
        tenant.site("big", "/sites/big");
        for (int n = 0; n < DRIVES; n++) {
            tenant.drive("big", drive(n), "Documents " + n);
        }
        for (int n = 0; n < LISTS; n++) {
            tenant.list("big", list(n), "List " + n);
        }
        tenant.file(drive(0), "a.txt", "A").file(drive(1), "b.txt", "B");
        for (int n = 0; n < 3; n++) {
            tenant.listItem(list(n), "item", "Item " + n);
        }
        return tenant;
    }

    private static SpecificationCase engineCase(GraphTenant tenant) {
        SpecificationCase engineCase = SpecificationCase.open().scripted(GRAPH).scripted(FILES);
        engineCase.source().script(tenant::answer);
        engineCase.source().answerHeaders(request -> tenant.headers());
        return engineCase;
    }

    private static List<String> positions(List<Message> messages, int from) {
        return messages.subList(from, messages.size()).stream().map(Message::position).toList();
    }

    private static long count(List<String> positions, String prefix, String infix) {
        return positions.stream().filter(position -> position.startsWith(prefix) && position.contains(infix))
                .count();
    }

    // what a run stored of each message: its position and its contents, less the manifest, which holds the times of
    // its requests
    private static List<String> stored(List<Message> messages) {
        return messages.stream().map(message -> message.position() + message.contents().entrySet().stream()
                .filter(entry -> !entry.getKey().equals("manifest.json")).sorted(Map.Entry.comparingByKey())
                .map(entry -> " " + entry.getKey() + "=" + new String(entry.getValue(), StandardCharsets.ISO_8859_1))
                .collect(Collectors.joining())).toList();
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.MINUTES)
    void aSiteOfSevenHundredDrivesAndListsIsWalkedAndAStoppedRunResumesToTheSameStream() throws InterruptedException {
        List<Message> undisturbed;
        try (SpecificationCase engineCase = engineCase(tenant())) {
            engineCase.run(TEXT).assertCompleted();
            undisturbed = engineCase.messages(TOPIC);
        }
        List<String> positions = positions(undisturbed, 0);
        assertEquals(positions.size(), positions.stream().distinct().count());
        assertEquals(1, count(positions, "site:", ":"));
        assertEquals(DRIVES, count(positions, "drive:", ":"));
        assertEquals(LISTS, count(positions, "list:", ":"));
        assertEquals(DRIVES + 2, count(positions, "item:", ":"), "each drive's root, and two files");
        assertEquals(3, count(positions, "listitem:", ":"));

        // stopped at random places, each time on a tenant of its own: the run it resumes is the one nothing disturbed
        SplittableRandom random = new SplittableRandom(7);
        for (int n = 0; n < 2; n++) {
            int at = random.nextInt(positions.size());
            String stop = positions.get(at);
            try (SpecificationCase engineCase = engineCase(tenant())) {
                Ending refused = engineCase.run(TEXT, RefusingContentStore.refusingFrom(engineCase.store(), TOPIC,
                        stop));
                assertTrue(refused.isFailed(), stop);
                List<Message> interrupted = engineCase.messages(TOPIC);
                engineCase.run(TEXT).assertCompleted();
                List<Message> resumed = engineCase.messages(TOPIC);
                assertEquals(List.of(), StreamGuarantees.broken(undisturbed, interrupted, resumed),
                        "stopped at " + stop);
                assertEquals(stored(undisturbed), stored(resumed), "stopped at " + stop);
            }
        }
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.MINUTES)
    void aLaterPassWritesOnlyWhatChangedAndADriveAndAListRemovedFromTheSiteAreGone() throws InterruptedException {
        GraphTenant tenant = tenant();
        try (SpecificationCase engineCase = engineCase(tenant)) {
            engineCase.run(TEXT).assertCompleted();
            int first = engineCase.messages(TOPIC).size();

            // nothing changed: nothing is written, the hash of each record is in the part of its drive or list
            engineCase.run(TEXT).assertCompleted();
            assertEquals(first, engineCase.messages(TOPIC).size());

            // a file changed, a drive and a list removed, in the middle of the sorted ids
            String goneDrive = tenant.driveId(drive(300));
            String goneList = tenant.listId(list(150));
            tenant.file(drive(1), "b.txt", "B, second edition").removeDrive(drive(300)).removeList(list(150));
            engineCase.run(TEXT).assertCompleted();
            List<String> second = positions(engineCase.messages(TOPIC), first);
            String site = tenant.siteId("big");
            assertEquals(3, second.size(), second::toString);
            assertEquals(List.of("drive:" + goneDrive + ":gone:3",
                            "item:" + tenant.driveId(drive(1)) + "/" + tenant.itemId(drive(1), "b.txt") + ":",
                            "list:" + site + "/" + goneList + ":gone:3").stream().sorted().toList(),
                    second.stream().map(position -> position.startsWith("item:")
                            ? position.substring(0, position.lastIndexOf(':') + 1) : position).sorted().toList());

            // and nothing again: the gone drive and list are not asked for, nor written again
            int third = engineCase.messages(TOPIC).size();
            engineCase.run(TEXT).assertCompleted();
            assertEquals(third, engineCase.messages(TOPIC).size());
        }
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.MINUTES)
    void whatTheTextStopsReadingInTheSiteIsUnreadAndNeverGone() throws InterruptedException {
        GraphTenant tenant = tenant();
        try (SpecificationCase engineCase = engineCase(tenant)) {
            engineCase.run(TEXT).assertCompleted();
            int first = engineCase.messages(TOPIC).size();

            // the text reads no list: each of the 250 is unread, Graph still gives them
            String goneDrive = tenant.driveId(drive(100));
            tenant.removeDrive(drive(100));
            engineCase.run(TEXT.replace("sites all", "sites all\n    lists none"))
                    .assertCompleted();
            List<String> second = positions(engineCase.messages(TOPIC), first);
            assertEquals(LISTS, count(second, "list:", ":unread:2"), () -> "size " + second.size());
            assertEquals(0, count(second, "list:", ":gone:"));
            assertEquals(0, count(second, "listitem:", ":"));
            assertEquals(List.of("drive:" + goneDrive + ":gone:2"),
                    second.stream().filter(position -> position.startsWith("drive:")).toList());
            assertEquals(LISTS + 1, second.size(), () -> "size " + second.size());

            // and no drive: each of the 449 is unread
            int third = engineCase.messages(TOPIC).size();
            engineCase.run(TEXT.replace("sites all", "sites all\n    drives none\n    lists none"))
                    .assertCompleted();
            List<String> fourth = positions(engineCase.messages(TOPIC), third);
            assertEquals(DRIVES - 1, count(fourth, "drive:", ":unread:3"), () -> "size " + fourth.size());
            assertEquals(0, count(fourth, "drive:", ":gone:"));
            assertEquals(DRIVES - 1, fourth.size(), () -> "size " + fourth.size());
        }
    }
}
