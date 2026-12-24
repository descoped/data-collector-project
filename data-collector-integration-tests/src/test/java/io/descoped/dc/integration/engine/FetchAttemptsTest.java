package io.descoped.dc.integration.engine;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreProvider;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.test.fetch.ScriptedFetcher;
import io.descoped.dc.test.fetch.ScriptedFetcher.Call;
import io.descoped.dc.test.fetch.ScriptedFetcher.Journal;
import io.descoped.dc.testkit.stream.StreamSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What dc does around each attempt of a fetcher of a provider, with the test fetcher {@link ScriptedFetcher}
 * ({@code scripted 1}), registered in this module's test resources, whose options say how it answers and whose
 * {@link Journal} says what it was given: only the request's own headers reach it, and none that is secret; a status
 * goes through {@code accept}, {@code retry while} and a busy source's wait; a body given as a file is streamed into
 * the items and deleted; an attempt that takes too long is cancelled, and the file of an answer that comes after is
 * deleted; an {@link java.io.IOException} is an attempt that failed; a fetcher that cannot be opened fails the request
 * with no more attempts; the fetchers are closed when the run ends; and a request whose URL, filled in, goes to the
 * origin of a source that signs fails before the fetcher is called. The URLs name a host that is never asked.
 */
class FetchAttemptsTest {

    static final String TOPIC = "files";

    /**
     * How a run ended, and the stream it wrote.
     *
     * @param failure what the run threw, or {@code null}
     * @param lines   the snapshot of the topic
     */
    record Outcome(Throwable failure, List<String> lines) {

        List<String> positions() {
            return lines.stream().filter(line -> line.startsWith("position ")).toList();
        }

        // the classes and messages of the failure and its causes
        String causes() {
            StringBuilder text = new StringBuilder();
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                text.append(cause.getClass().getName()).append(": ").append(cause.getMessage()).append('\n');
            }
            return text.toString();
        }

        boolean causedBy(Class<? extends Throwable> type) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (type.isInstance(cause)) {
                    return true;
                }
            }
            return false;
        }
    }

    static String journalName() {
        return "fetch-attempts-" + UUID.randomUUID();
    }

    // runs a text with the configuration, on a rawdata store in memory; the journal of the scripted fetcher is named
    static Outcome run(String text, String journal, Map<String, String> settings) throws Exception {
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("data.collector.content.store", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.put(ScriptedFetcher.JOURNAL_KEY, journal);
        configuration.putAll(settings);
        try (ContentStore store = ContentStoreProvider.open("rawdata",
                configuration)) {
            Throwable failure = null;
            try {
                Worker.newBuilder()
                        .specification(SpecificationCase.read(text))
                        .configuration(configuration)
                        .contentStore(store)
                        .keepContentStoreOpenOnWorkerCompletion(true)
                        .build()
                        .run();
            } catch (RuntimeException e) {
                failure = e;
            }
            return new Outcome(failure, StreamSnapshot.read(store, TOPIC).lines().toList());
        }
    }

    // a page through the scripted fetcher with the options, with request lines before its fetch with (headers) and
    // after it (accept, retry), whose items are stored
    static String page(String options, String before, String after) {
        return """
                specification SCRIPTED "fetched as a script says" {
                  uses api 1, jq 1, scripted 1
                  topic "files"

                  get page "https://site.example.test/items" {
                %s    fetch with scripted(%s)
                %s    items jq '.items[]' key jq '.id' {
                      store entry
                    }
                  }
                }
                """.formatted(line(before), options, line(after));
    }

    private static String line(String text) {
        return text.isEmpty() ? "" : "    " + text + "\n";
    }

    static final String ITEMS = "body = '{\"items\": [{\"id\": \"1\"}, {\"id\": \"2\"}]}'";

    static List<String> codes(String text) {
        return SpecificationCheck.of(SpecificationCase.read(text)).diagnostics().stream()
                .map(Diagnostic::code).distinct().toList();
    }

    // the request's own headers, its body's type and dc's User-Agent reach the fetcher; the source's never do
    @Test
    @Timeout(60)
    void thatOnlyTheRequestsOwnHeadersReachAFetcher() throws Exception {
        String journal = journalName();
        Outcome outcome = run("""
                specification SCRIPTED "fetched as a script says" {
                  uses api 1, jq 1, scripted 1
                  topic "files"
                  source "https://site.example.test" {
                    header X-Source = "from the source"
                  }

                  get page "/items" {
                    header Accept = "application/json"
                    fetch with scripted(%s)
                    items jq '.items[]' key jq '.id' {
                      store entry
                    }
                  }
                }
                """.formatted(ITEMS), journal, Map.of());

        assertNull(outcome.failure(), outcome::causes);
        assertEquals(List.of("position 1", "position 2"), outcome.positions());
        List<Call> calls = ScriptedFetcher.journal(journal).calls();
        assertEquals(1, calls.size());
        Map<String, List<String>> headers = calls.getFirst().headers();
        assertEquals(List.of("application/json"), headers.get("Accept"));
        assertTrue(headers.keySet().stream().anyMatch("User-Agent"::equalsIgnoreCase), headers::toString);
        assertFalse(headers.keySet().stream().anyMatch("X-Source"::equalsIgnoreCase), headers::toString);
    }

    // with no header line of its own, a fetcher is given what dc adds: its User-Agent and the Accept of what reads
    // the answer
    @Test
    @Timeout(60)
    void thatAFetcherIsGivenDcsUserAgentAndAccept() throws Exception {
        String journal = journalName();
        Outcome outcome = run("""
                specification SCRIPTED "fetched as a script says" {
                  uses api 1, jq 1, scripted 1
                  topic "files"

                  get page "https://site.example.test/items" {
                    fetch with scripted(%s)
                    items jq '.items[]' key jq '.id' {
                      store entry
                    }
                  }
                }
                """.formatted(ITEMS), journal, Map.of());

        assertNull(outcome.failure(), outcome::causes);
        Map<String, List<String>> headers = ScriptedFetcher.journal(journal).calls().getFirst().headers();
        assertEquals(List.of("application/json"), headers.get("Accept"), headers::toString);
        assertEquals(1, headers.get("User-Agent").size(), headers::toString);
        assertTrue(headers.get("User-Agent").getFirst().startsWith("data-collector"), headers::toString);
        assertNull(headers.get("Accept-Encoding"), "a fetcher negotiates its own coding: " + headers);
    }

    // a header of the request's own that is secret, by its name or by what it holds, never goes to a fetcher
    @Test
    void thatASecretHeaderOfTheRequestIsRefusedBeforeTheRun() {
        assertEquals(List.of(), codes(page(ITEMS, "header Accept = \"application/json\"", "")));
        assertEquals(List.of("fetch.credentials"), codes(page(ITEMS, "header Authorization = \"Bearer t\"", "")));
        assertEquals(List.of("fetch.credentials"), codes(page(ITEMS, "header X-Tenant = setting 'tenant'", "")));
        assertEquals(List.of("fetch.credentials"), codes(page(ITEMS, "header X-Tenant = \"${tenant}\"", "")
                .replace("  topic \"files\"\n", "  topic \"files\"\n  parameter tenant = setting 'tenant'\n")));
    }

    // a status accept does not take fails the attempt, every one of them
    @Test
    @Timeout(60)
    void thatAStatusAcceptDoesNotTakeFailsEachAttempt() throws Exception {
        String journal = journalName();
        Outcome outcome = run(page("status = '500', " + ITEMS, "", ""), journal, Map.of());

        assertNotNull(outcome.failure(), "the run fails");
        assertEquals(List.of(), outcome.positions());
        assertEquals(List.of(1, 2, 3), ScriptedFetcher.journal(journal).calls().stream().map(Call::attempt).toList());
    }

    // a status accept takes passes
    @Test
    @Timeout(60)
    void thatAStatusAcceptTakesPasses() throws Exception {
        String journal = journalName();
        Outcome outcome = run(page("status = '404', " + ITEMS, "", "accept 200, 404"), journal, Map.of());

        assertNull(outcome.failure(), outcome::causes);
        assertEquals(List.of("position 1", "position 2"), outcome.positions());
        assertEquals(1, ScriptedFetcher.journal(journal).calls().size());
    }

    // retry while sends the request again while the answer has its status
    @Test
    @Timeout(60)
    void thatRetryWhileSendsAgainWhileTheStatusHolds() throws Exception {
        String journal = journalName();
        Outcome outcome = run(page("status = '202, 202, 200', " + ITEMS, "", "retry while 202 every 10ms"), journal,
                Map.of());

        assertNull(outcome.failure(), outcome::causes);
        assertEquals(List.of("position 1", "position 2"), outcome.positions());
        assertEquals(3, ScriptedFetcher.journal(journal).calls().size());
    }

    // a 429 with Retry-After is a busy source: dc waits as told before the next attempt
    @Test
    @Timeout(60)
    void thatA429IsABusySourceThatIsWaitedFor() throws Exception {
        String journal = journalName();
        Outcome outcome = run(page("status = '429, 200', retryAfter = 1, " + ITEMS, "", ""), journal, Map.of());

        assertNull(outcome.failure(), outcome::causes);
        assertEquals(List.of("position 1", "position 2"), outcome.positions());
        List<Call> calls = ScriptedFetcher.journal(journal).calls();
        assertEquals(2, calls.size());
        Duration waited = Duration.ofNanos(calls.get(1).nanos() - calls.get(0).nanos());
        assertTrue(waited.compareTo(Duration.ofMillis(900)) >= 0, "waited " + waited);
    }

    // a fetcher follows no redirect: the one it gives dc follows, with the same fetcher and the request's own
    // headers, and the manifest keeps the URL asked for with the URL the fetch ended at and the count of hops
    @Test
    @Timeout(60)
    void thatARedirectAFetcherGivesIsFollowedWithTheSameFetcher() throws Exception {
        String journal = journalName();
        Outcome outcome = run(page("location = 'https://site.example.test/landing', " + ITEMS,
                "header Accept = \"application/json\"", ""), journal, Map.of());

        assertNull(outcome.failure(), outcome::causes);
        assertEquals(List.of("position 1", "position 2"), outcome.positions());
        List<Call> calls = ScriptedFetcher.journal(journal).calls();
        assertEquals(List.of("https://site.example.test/items", "https://site.example.test/landing"),
                calls.stream().map(Call::url).toList());
        assertEquals(List.of("application/json"), calls.get(1).headers().get("Accept"));
        assertTrue(outcome.lines().stream().anyMatch(line -> line.contains("\"final-url\":\"https://site.example.test"
                + "/landing\"") && line.contains("\"redirects\":1")), outcome.lines()::toString);
    }

    // a redirect a fetcher gives to another origin, a pre-signed download whose signature is in its path and its query,
    // is followed, and the manifest keeps it by its origin alone, as it does for http (the host is named by a limits
    // for block, so no name is resolved)
    @Test
    @Timeout(60)
    void thatARedirectAFetcherGivesToAnotherOriginIsStoredByItsOriginAlone() throws Exception {
        String journal = journalName();
        String signed = "https://files.example.test/sig-in-the-path-7f3a/report?X-Amz-Signature=sig-in-the-query-9c1d";
        String text = page("location = '" + signed + "', " + ITEMS, "", "").replace("  topic \"files\"\n", """
                  topic "files"
                  source "https://site.example.test" {
                    limits for "https://files.example.test" {
                      at most 1 at once
                    }
                  }
                """);
        Outcome outcome = run(text, journal, Map.of());

        assertNull(outcome.failure(), outcome::causes);
        assertEquals(List.of("https://site.example.test/items", signed), ScriptedFetcher.journal(journal).calls()
                .stream().map(Call::url).toList());
        assertTrue(outcome.lines().stream().anyMatch(line -> line.contains("\"final-url\":\"https://files.example.test"
                + "/****\"")), outcome.lines()::toString);
        assertTrue(outcome.lines().stream().noneMatch(line -> line.contains("sig-in-the-path-7f3a")
                || line.contains("sig-in-the-query-9c1d")), outcome.lines()::toString);
    }

    // a redirect a fetcher gives to a private address of a host the text does not name is refused before the fetcher
    // is asked for it
    @Test
    @Timeout(60)
    void thatARedirectAFetcherGivesToAPrivateAddressIsRefused() throws Exception {
        String journal = journalName();
        Outcome outcome = run(page("location = 'https://10.0.0.1/landing', " + ITEMS, "", ""), journal, Map.of());

        assertTrue(outcome.causes().contains("address.refused"), outcome::causes);
        assertEquals(List.of("https://site.example.test/items"), ScriptedFetcher.journal(journal).calls().stream()
                .map(Call::url).toList());
    }

    // a body given as a file is written into the item stream, split there, and the file deleted
    @Test
    @Timeout(60)
    void thatABodyGivenAsAFileIsStreamedIntoTheItemsAndDeleted(@TempDir Path folder) throws Exception {
        String journal = journalName();
        Outcome outcome = run("""
                specification SCRIPTED "fetched as a script says" {
                  uses api 1, jq 1, scripted 1
                  topic "files"

                  get page "https://site.example.test/items" {
                    fetch with scripted(file = true, folder = '%s', body = '[{"id": "1"}, {"id": "2"}]')
                    items json-items key jq '.id' {
                      store entry
                    }
                  }
                }
                """.formatted(folder.toAbsolutePath()), journal, Map.of());

        assertNull(outcome.failure(), outcome::causes);
        assertEquals(List.of("position 1", "position 2"), outcome.positions());
        List<Path> files = ScriptedFetcher.journal(journal).files();
        assertEquals(1, files.size());
        assertFalse(Files.exists(files.getFirst()), "the file is deleted once it is read");
    }

    // what a fetcher gives is held to the most of a body, as http's answer is: as bytes, or as a file, which is deleted;
    // it is not tried again
    @Test
    @Timeout(60)
    void thatAFetchersBodyOverTheMostFails(@TempDir Path folder) throws Exception {
        for (boolean file : new boolean[]{false, true}) {
            String journal = journalName();
            String options = file ? "file = true, folder = '" + folder.toAbsolutePath() + "', " + ITEMS : ITEMS;

            Outcome outcome = run(page(options, "", ""), journal, Map.of("data.collector.http.max-body-bytes", "10"));

            assertTrue(outcome.causes().contains("response.too-large: The response from https://site.example.test"),
                    outcome::causes);
            assertEquals(List.of(), outcome.positions());
            assertEquals(1, ScriptedFetcher.journal(journal).calls().size(), "not tried again");
            ScriptedFetcher.journal(journal).files().forEach(given -> assertFalse(Files.exists(given)));
        }
    }

    // an attempt that takes longer than the request timeout is cancelled and fails
    @Test
    @Timeout(60)
    void thatAnAttemptThatTakesTooLongIsCancelled() throws Exception {
        String journal = journalName();
        Outcome outcome = run(page("delay = 30000, " + ITEMS, "", ""), journal, Map.of(
                "data.collector.http.request-timeout", "PT1S",
                "data.collector.http.attempts", "1"));

        assertTrue(outcome.causedBy(TimeoutException.class), outcome::causes);
        assertEquals(1, ScriptedFetcher.journal(journal).calls().size());
    }

    // the answer of a fetcher that outlasts the timeout and its interrupt is not read, and its file is deleted
    @Test
    @Timeout(60)
    void thatTheFileOfAnAnswerAfterTheTimeoutIsDeleted(@TempDir Path folder) throws Exception {
        String journal = journalName();
        Outcome outcome = run(page("delay = 2500, stubborn = true, file = true, folder = '"
                + folder.toAbsolutePath() + "', " + ITEMS, "", ""), journal, Map.of(
                "data.collector.http.request-timeout", "PT1S",
                "data.collector.http.attempts", "1"));

        assertTrue(outcome.causedBy(TimeoutException.class), outcome::causes);
        List<Path> files = ScriptedFetcher.journal(journal).files();
        assertEquals(1, files.size());
        // the fetcher answers after its delay, when the run has ended: the file is gone soon after
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (Files.exists(files.getFirst()) && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertFalse(Files.exists(files.getFirst()), "the file of the late answer is deleted");
    }

    // an IOException is an attempt that failed, and the request is tried again; the fetcher is opened once and
    // closed when the run ends
    @Test
    @Timeout(60)
    void thatAFetchThatThrowsIsTriedAgainAndTheFetcherClosedAtTheEnd() throws Exception {
        String journal = journalName();
        Outcome outcome = run("""
                specification SCRIPTED "fetched as a script says" {
                  uses api 1, jq 1, scripted 1
                  topic "files"

                  get page "https://site.example.test/items" {
                    fetch with scripted(failures = 2, %s)
                    items jq '.items[]' key jq '.id' {
                      store entry
                      call detail(id = jq '.id')
                    }
                  }

                  get detail(id) "https://site.example.test/items/${id}" {
                    fetch with scripted()
                    store detail
                  }
                }
                """.formatted(ITEMS), journal, Map.of());

        assertNull(outcome.failure(), outcome::causes);
        assertEquals(List.of("position 1", "position 2"), outcome.positions());
        Journal written = ScriptedFetcher.journal(journal);
        List<Call> page = written.calls().stream().filter(call -> call.url().endsWith("/items")).toList();
        assertEquals(List.of(1, 2, 3), page.stream().map(Call::attempt).toList());
        assertEquals(5, written.calls().size());
        assertEquals(1, written.opens());
        assertEquals(1, written.closes());
    }

    // the message of another library's exception may hold a URL's query, a part of a document or a value: the run's
    // failure, which GET /health and the server's log print whole, tells the class of the fetcher's failure and
    // keeps neither its message nor the exception as a cause
    @Test
    @Timeout(60)
    void thatTheMessageOfAFetchersFailureIsNotInTheRunsFailure() throws Exception {
        String marker = "MARKER-" + UUID.randomUUID();
        Outcome outcome = run(page("breaks = 'https://files.example.test/doc?sig=" + marker + "'", "", ""),
                journalName(), Map.of());

        assertNotNull(outcome.failure(), "the run fails");
        StringWriter trace = new StringWriter();
        outcome.failure().printStackTrace(new PrintWriter(trace));
        assertFalse(trace.toString().contains(marker), trace.toString());
        assertTrue(trace.toString().contains("The fetcher scripted failed with java.io.IOException"),
                trace.toString());
    }

    // a fetcher its provider cannot open fails the request at once: it is not opened again for another attempt
    @Test
    @Timeout(60)
    void thatAFetcherThatCannotBeOpenedFailsTheRequestWithNoMoreAttempts() throws Exception {
        String journal = journalName();
        Outcome outcome = run(page(ITEMS, "", ""), journal, Map.of(ScriptedFetcher.FAIL_OPEN_KEY, "true"));

        assertTrue(outcome.causes().contains("The fetcher scripted could not be opened: it failed with"
                + " java.lang.IllegalStateException"), outcome::causes);
        assertFalse(outcome.causes().contains("told not to open"), "the provider's message is not shown");
        Journal written = ScriptedFetcher.journal(journal);
        assertEquals(1, written.opens());
        assertEquals(List.of(), written.calls());
    }

    // a URL that the run fills in to the origin of a source with a signer is refused at the request, before the
    // fetcher is called: the source's signer would sign it, and a fetcher may make requests of its own
    @Test
    @Timeout(60)
    void thatAUrlFilledInToTheSigningSourceFailsBeforeTheFetcher() throws Exception {
        String journal = journalName();
        Outcome outcome = run("""
                specification SCRIPTED "fetched as a script says" {
                  uses api 1, jq 1, scripted 1, hmac 1
                  topic "files"
                  parameter target = "https://site.example.test/items"
                  source "https://site.example.test" {
                    signed by hmac.sha256(keyId = 'k', secret = setting 'hmac.secret')
                  }

                  get page "${target}" {
                    fetch with scripted(%s)
                    items jq '.items[]' key jq '.id' {
                      store entry
                    }
                  }
                }
                """.formatted(ITEMS), journal, Map.of());

        assertTrue(outcome.causes().contains("The request through the fetcher scripted has a login or a signer"),
                outcome::causes);
        assertEquals(List.of(), outcome.positions());
        assertEquals(List.of(), ScriptedFetcher.journal(journal).calls());
    }
}
