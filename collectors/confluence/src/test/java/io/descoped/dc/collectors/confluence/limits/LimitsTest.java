package io.descoped.dc.collectors.confluence.limits;

import io.descoped.dc.collectors.confluence.Confluence;
import io.descoped.dc.collectors.confluence.simulator.Atlassian;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.SpecificationCase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The limits: the hourly quota of points is met by 429 with Retry-After, which the text does nothing about. A wait
 * within data.collector.http.retry-after.max is waited, and the harvest goes on to the same stream as one that was never
 * refused; a wait past it fails the run at once, naming the key, and the next run, in the quota's next hour, resumes
 * the harvest in the same topic and gives the golden stream. The simulator's clock stands still seconds before the top
 * of an hour, and moves to the next hour where a request is refused, so that no wall time decides what the test sees.
 */
class LimitsTest {

    static final String RETRY_AFTER_MAX = "data.collector.http.retry-after.max";

    @TempDir
    Path secretsDir;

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
            return Files.readString(Confluence.GOLDEN.resolve(Confluence.FULL).resolve(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // the points a whole harvest takes, from a run that is never refused, on a simulated Atlassian of its own
    long costOfAHarvest() throws InterruptedException {
        Atlassian free = new Atlassian();
        try (SpecificationCase engineCase = Confluence.open(free, secretsDir)) {
            engineCase.run(Confluence.spec(Confluence.OAUTH)).assertCompleted();
        }
        return free.points().total();
    }

    // a pool of about half the harvest: the quota refuses, the wait is a Retry-After of two seconds, the hour ends where
    // the request was refused, and the rest of the harvest fits in the next hour
    @Test
    @Timeout(120)
    void aRetryAfterWithinTheMostIsWaitedAndTheStreamIsTheSame() throws Exception {
        long total = costOfAHarvest();
        assertTrue(total > 40, "points of a harvest: " + total);
        Atlassian atlassian = new Atlassian();
        atlassian.clock().stand(Instant.parse("2026-12-10T11:59:58Z"));
        atlassian.points().budget(total / 2 + 8);
        atlassian.points().hourEndsAtRefusal(true);
        try (SpecificationCase engineCase = Confluence.open(atlassian, secretsDir)) {
            engineCase.run(Confluence.spec(Confluence.OAUTH)).assertCompleted();
            assertTrue(atlassian.gateway().refusals() >= 1, "the quota refused no request");
            assertEquals(golden("stream.txt"), Confluence.snapshot(engineCase, Confluence.TOPIC));
            // the golden page marks, each page with its hashes and its next; only the times a pass started and
            // carries are this run's clock, not the golden run's
            assertEquals(withoutStarted(golden("pages.txt")),
                    withoutStarted(Confluence.snapshot(engineCase, Confluence.TOPIC + "-pages")));
        }
        assertEquals(total, atlassian.points().total(), "each request is paid once, a refused one not at all");
    }

    // a Retry-After of two minutes, past the most the operator allows: the run fails at the 429, and says which key
    // to raise; the next run, in the hour after, resumes the harvest in the same topic, and gives the golden stream
    @Test
    @Timeout(120)
    void aRetryAfterPastTheMostFailsTheRunAndTheNextRunResumesIt() throws Exception {
        Atlassian atlassian = new Atlassian();
        try (SpecificationCase engineCase = Confluence.open(atlassian, secretsDir).configure(RETRY_AFTER_MAX, "PT5S")) {
            atlassian.clock().stand(Instant.parse("2026-12-10T11:58:00Z"));
            atlassian.points().budget(40);
            Ending failed = engineCase.run(Confluence.spec(Confluence.OAUTH));
            failed.assertFailed(RETRY_AFTER_MAX);
            assertTrue(atlassian.gateway().refusals() >= 1);
            List<String> before = positions(Confluence.snapshot(engineCase, Confluence.TOPIC));
            assertTrue(before.size() < 32, "the run got part of the harvest: " + before.size());

            // the next hour, with a pool that holds the rest: the next run resumes the harvest in the same topic, each
            // listing by its own records, and the topic's stream is the golden one
            atlassian.clock().stand(Instant.parse("2026-12-10T12:00:01Z"));
            atlassian.points().budget(Long.MAX_VALUE);
            engineCase.run(Confluence.spec(Confluence.OAUTH)).assertCompleted();
            assertEquals(positions(golden("stream.txt")), positions(Confluence.snapshot(engineCase, Confluence.TOPIC)));
        }
    }
}
