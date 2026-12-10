package io.descoped.dc.collectors.confluence;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import javax.inject.Inject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The limits: the hourly quota of points is met by 429 with Retry-After, which the text does nothing about. A wait
 * within data.collector.http.retry-after.max is waited, and the harvest goes on to the same stream as one that was never
 * refused; a wait past it fails the run at once, naming the key, and the next run, in the quota's next hour, resumes
 * the harvest in the same topic and gives the golden stream. The simulator's clock stands still seconds before the top of an hour, and
 * moves to the next hour where a request is refused, so that no wall time decides what the test sees.
 */
@ExtendWith(TestServerExtension.class)
class ConfluenceLimitsTest {

    static final String RETRY_AFTER_MAX = "data.collector.http.retry-after.max";

    @Inject
    TestServer testServer;

    @TempDir
    Path secretsDir;

    @BeforeEach
    void reset() {
        ConfluenceSources.reset();
    }

    // the positions of a snapshot, in the order of the stream
    static List<String> positions(String snapshot) {
        return snapshot.lines().filter(line -> line.startsWith("position ")).toList();
    }

    // a page topic with the times of the run's clock left out: when each pass started, and the since it carries
    static String withoutStarted(String pages) {
        return pages.replaceAll("\"(started|since)\":\"[^\"]*\"", "\"$1\":\"*\"");
    }

    static String golden(String file) {
        try {
            return Files.readString(Harvest.GOLDEN.resolve(ConfluenceGoldenRunTest.GOLDEN).resolve(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // the points a whole harvest takes, from a run that is never refused, on a topic of its own
    long costOfAHarvest(Map<String, String> configuration) throws Exception {
        try (ContentStore contentStore = Harvest.store(configuration)) {
            Harvest.run(Harvest.OAUTH, configuration, contentStore, Map.of(), null);
        }
        long total = ConfluenceSources.points().total();
        ConfluenceSources.reset();
        return total;
    }

    // a pool of about half the harvest: the quota refuses, the wait is a Retry-After of two seconds, the hour ends where
    // the request was refused, and the rest of the harvest fits in the next hour
    @Test
    @Timeout(120)
    void aRetryAfterWithinTheMostIsWaitedAndTheStreamIsTheSame() throws Exception {
        Map<String, String> configuration = Harvest.configuration(testServer, secretsDir, Map.of());
        long total = costOfAHarvest(configuration);
        assertTrue(total > 40, "points of a harvest: " + total);
        ConfluenceSources.clock().stand(Instant.parse("2026-12-10T11:59:58Z"));
        ConfluenceSources.points().budget(total / 2 + 8);
        ConfluenceSources.points().hourEndsAtRefusal(true);
        try (ContentStore contentStore = Harvest.store(configuration)) {
            Harvest.run(Harvest.OAUTH, configuration, contentStore, Map.of(), null);
            assertTrue(ConfluenceSources.confluence().refusals() >= 1, "the quota refused no request");
            assertEquals(golden("stream.txt"), Harvest.snapshot(contentStore, Harvest.TOPIC));
            // the golden page marks, each page with its hashes and its next; only the times a pass started and
            // carries are this run's clock, not the golden run's
            assertEquals(withoutStarted(golden("pages.txt")),
                    withoutStarted(Harvest.snapshot(contentStore, Harvest.TOPIC + "-pages")));
        }
        assertEquals(total, ConfluenceSources.points().total(), "each request is paid once, a refused one not at all");
    }

    // a Retry-After of two minutes, past the most the operator allows: the run fails at the 429, and says which key
    // to raise; the next run, in the hour after, resumes the harvest in the same topic, and gives the golden stream
    @Test
    @Timeout(120)
    void aRetryAfterPastTheMostFailsTheRunAndTheNextRunResumesIt() throws Exception {
        Map<String, String> configuration = Harvest.configuration(testServer, secretsDir, Map.of(RETRY_AFTER_MAX, "PT5S"));
        try (ContentStore contentStore = Harvest.store(configuration)) {
            ConfluenceSources.clock().stand(Instant.parse("2026-12-10T11:58:00Z"));
            ConfluenceSources.points().budget(40);
            RuntimeException failure = assertThrows(RuntimeException.class,
                    () -> Harvest.run(Harvest.OAUTH, configuration, contentStore, Map.of(), null));
            boolean names = false;
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                names |= String.valueOf(cause.getMessage()).contains(RETRY_AFTER_MAX);
            }
            assertTrue(names, "the failure names " + RETRY_AFTER_MAX + ": " + failure);
            assertTrue(ConfluenceSources.confluence().refusals() >= 1);
            List<String> before = positions(Harvest.snapshot(contentStore, Harvest.TOPIC));
            assertTrue(before.size() < 32, "the run got part of the harvest: " + before.size());

            // the next hour, with a pool that holds the rest: the next run resumes the harvest in the same topic, each
            // listing by its own records, and the topic's stream is the golden one
            ConfluenceSources.clock().stand(Instant.parse("2026-12-10T12:00:01Z"));
            ConfluenceSources.points().budget(Long.MAX_VALUE);
            Harvest.run(Harvest.OAUTH, configuration, contentStore, Map.of(), null);
            assertEquals(positions(golden("stream.txt")), positions(Harvest.snapshot(contentStore, Harvest.TOPIC)));
        }
    }
}
