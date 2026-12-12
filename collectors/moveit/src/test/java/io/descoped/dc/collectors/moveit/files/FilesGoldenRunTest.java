package io.descoped.dc.collectors.moveit.files;

import io.descoped.dc.collectors.moveit.MoveIt;
import io.descoped.dc.collectors.moveit.simulator.MoveItTransfer;
import io.descoped.dc.testkit.SpecificationCase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Golden runs of moveit-test-spec.dc, unedited, against the simulated MOVEit Transfer (MoveItTransfer, built from its
 * public REST API reference: 23 made-up files in the root folder, read 5 to a page), compared with the golden streams
 * in golden/moveit-test. The text logs in with a user name it reads as a setting and a password it reads as a secret,
 * which the operator binds to the server's origin.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
class FilesGoldenRunTest {

    static final String SPEC = "moveit-test";
    static final String TOPIC = "moveit-test";
    static final String PASSWORD = "moveIt.server.password";
    static final String FILES = MoveItTransfer.API + "/folders/" + MoveItTransfer.ROOT_ID + "/files";

    @TempDir
    Path secrets;

    // the case of the specification: its read-ahead, as its task gives it, the setting it reads, the secrets provider
    // that holds its password, and the origin the password may go to
    SpecificationCase open(MoveItTransfer moveIt) {
        return SpecificationCase.open().serve(moveIt).readAhead(8)
                .configure("data.collector.settings.moveIt.server.username", MoveItTransfer.USERNAME)
                .secrets(secrets, Map.of(PASSWORD, MoveItTransfer.PASSWORD))
                .bindOrigins(PASSWORD, MoveIt.ORIGIN);
    }

    static List<String> pageRequests(MoveItTransfer moveIt) {
        return moveIt.requests().stream().filter(request -> request.startsWith("GET " + FILES + "?")).toList();
    }

    static String page(int page) {
        return "GET " + FILES + "?page=" + page + "&perPage=5&sortDirection=asc&sortField=uploadStamp";
    }

    // the grant, the folders, pages 1 to 5 (5, 5, 5, 5 and 3 files) and each file's download
    @Test
    @Timeout(120)
    void files() throws Exception {
        MoveItTransfer moveIt = new MoveItTransfer(MoveIt.ORIGIN);
        try (SpecificationCase engineCase = open(moveIt)) {
            engineCase.run(MoveIt.spec(SPEC));
            assertEquals(List.of(page(1), page(2), page(3), page(4), page(5)), pageRequests(moveIt));
            assertEquals(2 + 5 + 23, moveIt.requests().size(), moveIt.requests().toString());
            MoveIt.assertGolden(engineCase, TOPIC, SPEC, "stream.txt");
            MoveIt.assertGolden(engineCase, TOPIC + "-pages", SPEC, "pages.txt");
        }
    }

    // the first run is cut after page 2's entries, with page 3 asked for ahead; the second resumes the feed at the next
    // page of the last page kept (page 3) and publishes no page or entry twice, so both streams are those of one whole
    // run
    @Test
    @Timeout(120)
    void filesStopAndContinue() throws Exception {
        MoveItTransfer moveIt = new MoveItTransfer(MoveIt.ORIGIN);
        try (SpecificationCase engineCase = open(moveIt)) {
            engineCase.limit(14).run(MoveIt.spec(SPEC));
            List<String> first = pageRequests(moveIt);
            engineCase.noLimit().run(MoveIt.spec(SPEC));
            List<String> all = pageRequests(moveIt);
            assertEquals(List.of(page(1), page(2), page(3)), first);
            assertEquals(List.of(page(3), page(4), page(5)), all.subList(first.size(), all.size()));
            MoveIt.assertGolden(engineCase, TOPIC, SPEC, "stream.txt");
            MoveIt.assertGolden(engineCase, TOPIC + "-pages", SPEC, "pages.txt");
        }
    }
}
