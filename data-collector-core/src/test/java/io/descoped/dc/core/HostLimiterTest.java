package io.descoped.dc.core;

import io.descoped.dc.api.error.RunFailedException;
import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.observer.HostEvent;
import io.descoped.dc.api.observer.LimitWindow;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.testkit.simulator.Capacity;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Run;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The host limiter in the engine (the host limiter plan, section 10), each case the text of a specification against
 * the scripted source, whose host may be a capacity model: its latency rises with its load, and it answers 503 above
 * its capacity, 429 with Retry-After above a rate, and a challenge to a burst. What is asserted is what a caller sees:
 * the requests the source got (when, and how many were in flight at it), how each run ended, and the limiter's events.
 * The bands are wide, so a slow machine with one processor holds them; each case sets the run's threads itself.
 */
class HostLimiterTest {

    static String items(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(id -> "{\"id\": \"" + id + "\"}")
                .collect(Collectors.joining(", ", "{\"items\": [", "]}"));
    }

    static List<String> positions(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(String::valueOf).toList();
    }

    // a list on the host of the source, whose every item calls for its document; the source's block as given, or none
    static String documents(String topic, String source, String documentUrl) {
        String block = source.isEmpty() ? "" : " {\n    " + source + "\n  }";
        return """
                specification LIMITED "documents" {
                  uses api 1, jq 1
                  topic "%s"
                  source "https://source.test"%s

                  get list "/items" {
                    items jq '.items[]' key jq '.id' {
                      store item
                      call doc(id = jq '.id')
                    }
                  }

                  get doc(id) "%s" {
                    store doc
                  }
                }
                """.formatted(topic, block, documentUrl);
    }

    // a limits block of the source's host with the lines given, as a line of the source's block
    static String limits(String lines) {
        return "limits {\n      " + lines + "\n    }";
    }

    // the list, or a document after a delay
    static Answer listOrDocument(Received request, int count, Duration delay) {
        return request.path().endsWith("/items") ? Answer.json(items(count)) : Answer.json("{}").after(delay);
    }

    static List<Received> documentRequests(EngineCase engineCase, String prefix) {
        return engineCase.source().requests().stream().filter(request -> request.path().startsWith(prefix)).toList();
    }

    // the limits a run's events told, in the order told, each with the limit it replaced
    static final class Limits implements EngineObserver {
        final List<Integer> from = Collections.synchronizedList(new ArrayList<>());
        final List<Integer> to = Collections.synchronizedList(new ArrayList<>());
        final List<String> paused = Collections.synchronizedList(new ArrayList<>());
        final List<String> blocked = Collections.synchronizedList(new ArrayList<>());
        final List<String> refused = Collections.synchronizedList(new ArrayList<>());
        final List<LimitWindow> windows = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void limitWindowEnded(HostEvent host, LimitWindow window) {
            if (host.host().equals("source.test")) {
                windows.add(window);
            }
        }

        @Override
        public void retryRefused(HostEvent host) {
            refused.add(host.host());
        }

        @Override
        public void limitChanged(HostEvent host, int from, int to, String why) {
            if (host.host().equals("source.test")) {
                synchronized (this) {
                    this.from.add(from);
                    this.to.add(to);
                }
            }
        }

        @Override
        public void hostPaused(HostEvent host, Instant until, String why) {
            paused.add(host.host() + ": " + why);
        }

        @Override
        public void hostBlocked(HostEvent host, String why, boolean last) {
            blocked.add(host.host() + ": " + why);
        }
    }

    // A host that takes 3 at once, answering in 20 ms when idle, and 503 to a fourth: dc starts at its 6 threads, cuts
    // on the first 503s, and settles where the host answers: after the first third of the run, few requests come
    // above the capacity, and the limit's cuts keep it in a band below it (see assertBand). Where the run ends among
    // the windows is a matter of time, so the band is read from the cuts and the probes, not from the last limit told
    @Test
    @Timeout(120)
    void thatTheLimitSettlesInABandBelowTheCapacity() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.configure("data.collector.worker.threads", "6")
                    .configure("data.collector.http.backoff.first", "PT0.05S")
                    .configure("data.collector.http.backoff.max", "PT0.2S");
            Limits limits = new Limits();
            engineCase.listen(limits);
            Capacity host = Capacity.of(3, Duration.ofMillis(20), request -> listOrDocument(request, 90,
                    Duration.ZERO));
            host.install(engineCase.source());

            Ending ending = engineCase.run(documents("settles", "", "/docs/${id}"));

            assertEquals(RunStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(positions(90), engineCase.positions("settles"));
            List<Received> requests = engineCase.source().requests();
            List<Received> settled = requests.subList(requests.size() / 3, requests.size());
            long above = settled.stream().filter(request -> request.inFlight() > 3).count();
            assertTrue(above * 10 <= settled.size(), "at most a tenth above the capacity once settled: " + above
                    + " of " + settled.size());
            List<Integer> from;
            List<Integer> to;
            synchronized (limits) {
                from = List.copyOf(limits.from);
                to = List.copyOf(limits.to);
            }
            assertBand(3, 6, from, to);
        }
    }

    // The band of a limit below a host's capacity, read from the limits a run told, each with the limit it replaced,
    // for a run that starts at start. Each fact is about one event, never about the order of two: a gate tells
    // what it decided after it leaves its lock, so two answers handled at once, on a loaded machine, may be told in
    // the other order. The limit is cut; every cut but the one that leaves the start lands in 1..capacity; the limit
    // grows by one a window and passes the capacity only by a probe, which the host's 503s cut. A window ends after its
    // own answers, and a cut follows the 503 that is answered: a 503 of the probe's window that is answered after the
    // window ended finds the limit one step on, at the capacity and two, and cuts it from there. The limit goes no
    // further. It cannot say more, as the host sees only the attempts that come at once and a client that is slow to
    // send them leaves a probe clean; what the host sees is held beside it, by the requests above its capacity once
    // settled
    static void assertBand(int capacity, int start, List<Integer> from, List<Integer> to) {
        String told = from + " to " + to;
        List<Integer> cuts = IntStream.range(0, to.size()).filter(i -> to.get(i) < from.get(i)).boxed().toList();
        assertFalse(cuts.isEmpty(), "the limit was cut: " + told);
        for (int cut : cuts) {
            assertTrue(from.get(cut) == start || to.get(cut) >= 1 && to.get(cut) <= capacity, "every cut but the "
                    + "one from the start is to a band below the capacity: " + told);
        }
        for (int i = 0; i < to.size(); i++) {
            assertTrue(to.get(i) - from.get(i) <= 1, "a clean window adds one: " + told);
            assertTrue(to.get(i) <= capacity + 2, "the limit passes the capacity by a probe and the step a late 503 "
                    + "finds it at, no further: " + told);
        }
    }

    // what assertBand holds, on limits a run told: the run a loaded machine made (the probe's 503 came after its
    // window ended: 4 to 5, then cut to 3) is in the band, told in either order, as are a probe the run ends in and a
    // run that ends at the step past it; a limit that is never cut, one cut by too little to land in the band, and one
    // that grows by more than one or climbs past the step a late 503 finds it at are not
    @Test
    void thatTheBandIsReadFromTheCutsAndTheProbes() {
        assertBand(3, 6, List.of(6, 4, 2, 3, 4, 2, 3, 4, 5), List.of(4, 2, 3, 4, 2, 3, 4, 5, 3));
        assertBand(3, 6, List.of(4, 6, 2, 3, 4, 2, 3, 4, 5), List.of(2, 4, 3, 4, 2, 3, 4, 5, 3));
        assertBand(3, 6, List.of(6, 4, 2, 3, 4, 2, 3), List.of(4, 2, 3, 4, 2, 3, 4));
        assertBand(3, 6, List.of(6, 4, 2, 3, 4), List.of(4, 2, 3, 4, 5));
        assertNoBand(3, 6, List.of(3, 4), List.of(4, 5));
        assertNoBand(3, 6, List.of(6, 5, 4), List.of(5, 4, 4));
        assertNoBand(3, 6, List.of(6, 4, 2), List.of(4, 2, 5));
        assertNoBand(3, 6, List.of(6, 4, 5, 6), List.of(4, 5, 6, 5));
    }

    private static void assertNoBand(int capacity, int start, List<Integer> from, List<Integer> to) {
        assertThrows(AssertionError.class, () -> assertBand(capacity, start, from, to), from + " to " + to);
    }

    // at most 3 at once and 20 per second: thirty documents with 8 threads, each answered in 30 ms; the source never
    // has more than three in flight, and no second has more than twenty starts, with a margin of two. Each window the
    // limiter ended is told, within the caps: its limit, the limit after and its spacing, its answers and latencies
    @Test
    @Timeout(120)
    void thatTheDeclaredCapsAreNeverPassed() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.configure("data.collector.worker.threads", "8");
            Limits limits = new Limits();
            engineCase.listen(limits);
            engineCase.source().script(request -> listOrDocument(request, 30, Duration.ofMillis(30)));

            Ending ending = engineCase.run(documents("caps", limits("""
                    at most 3 at once
                          at most 20 per second"""), "/docs/${id}"));

            assertEquals(RunStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertTrue(engineCase.source().maxInFlight() <= 3, "at most three: " + engineCase.source().maxInFlight());
            List<Received> requests = engineCase.source().requests();
            for (Received from : requests) {
                long inASecond = requests.stream().filter(request -> !request.at().isBefore(from.at())
                        && Duration.between(from.at(), request.at()).toMillis() < 1_000).count();
                assertTrue(inASecond <= 20 + 2, "in the second from " + from + ": " + inASecond);
            }
            assertEquals(positions(30), engineCase.positions("caps"));
            assertFalse(limits.windows.isEmpty(), "the windows that ended are told");
            for (LimitWindow window : limits.windows) {
                assertTrue(window.limit() <= 3 && window.next() <= 3, "within the caps: " + window);
                assertTrue(window.spacing().compareTo(Duration.ofMillis(50)) >= 0, "20 per second: " + window);
                assertTrue(window.answers() >= 1 && window.inUse() <= 3, window::toString);
                assertTrue(window.p50() == null || window.p50().compareTo(window.p90()) <= 0, window::toString);
            }
        }
    }

    // one document answers 429 with Retry-After: 2; the host is paused: no request of the run starts within the two
    // seconds after it (a request already on its way may come just after the 429), and the run completes
    @Test
    @Timeout(120)
    void thatARetryAfterHoldsEveryRequestToTheHost() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.configure("data.collector.worker.threads", "4");
            Limits limits = new Limits();
            engineCase.listen(limits);
            engineCase.source().script(request -> "/docs/5".equals(request.path()) && request.repeat() == 0
                    ? Answer.text(429, "busy") : listOrDocument(request, 20, Duration.ofMillis(10)));
            engineCase.source().answerHeaders(request -> "/docs/5".equals(request.path()) && request.repeat() == 0
                    ? Map.of("Retry-After", "2") : Map.of());

            Ending ending = engineCase.run(documents("paused", "", "/docs/${id}"));

            assertEquals(RunStatus.COMPLETED, ending.status(), ending.causes()::toString);
            Instant told = engineCase.source().requests().stream().filter(request -> request.path().equals("/docs/5"))
                    .findFirst().orElseThrow().at();
            for (Received request : engineCase.source().requests()) {
                long after = Duration.between(told, request.at()).toMillis();
                assertFalse(after > 300 && after < 1_900, "no start within the pause: " + request + " " + after
                        + " ms after the 429");
            }
            assertEquals(List.of("source.test: status 429 with Retry-After"), limits.paused);
            assertEquals(positions(20), engineCase.positions("paused"));
        }
    }

    // the embedding API's promise: a failed run holds a RunFailedException among its causes, whichever class of a
    // package core does not export the run ended with
    static void assertRunFailure(Ending ending) {
        boolean found = false;
        for (Throwable cause = ending.failure(); cause != null; cause = cause.getCause()) {
            found |= cause instanceof RunFailedException;
        }
        assertTrue(found, () -> "no RunFailedException among " + ending.causes());
    }

    // a document answers a challenge (status 200 with cf-mitigated): the run on that host ends FAILED, saying which
    // host and why, with no URL; no request of it starts after the challenge but those already on their way, and a run
    // on another host at the same time completes
    @Test
    @Timeout(120)
    void thatABlockStopsTheHostAndTheRunSaysWhy() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.configure("data.collector.worker.threads", "3");
            engineCase.settings().route("https://other.test");
            Limits limits = new Limits();
            engineCase.listen(limits);
            engineCase.source().script(request -> switch (request.path()) {
                case "/docs/4" -> new Answer(200, "text/html", Capacity.CHALLENGE.getBytes(StandardCharsets.UTF_8), Duration.ZERO);
                case "/items", "/other/items" -> Answer.json(items(30));
                default -> Answer.json("{}").after(Duration.ofMillis(20));
            });
            engineCase.source().answerHeaders(request -> "/docs/4".equals(request.path())
                    ? Map.of("cf-mitigated", "challenge") : Map.of());

            Run blocked = engineCase.start(documents("blocked", "", "/docs/${id}"));
            Run other = engineCase.start(documents("other", "", "https://other.test/other/docs/${id}")
                    .replace("get list \"/items\"", "get list \"https://other.test/other/items\""));
            Ending ending = blocked.awaitEnd();
            Ending otherEnding = other.awaitEnd();

            assertEquals(RunStatus.FAILED, ending.status());
            assertTrue(ending.causes().stream().anyMatch(cause -> cause.startsWith("HostBlockedException: The host"
                    + " source.test blocked dc (a cf-mitigated header): its requests are not sent while the block "
                    + "is active")), ending.causes()::toString);
            assertRunFailure(ending);
            assertFalse(ending.causes().toString().contains("/docs/"), "no URL in why");
            Instant challenge = documentRequests(engineCase, "/docs/4").getFirst().at();
            long later = documentRequests(engineCase, "/docs/").stream()
                    .filter(request -> Duration.between(challenge, request.at()).toMillis() > 300).count();
            assertEquals(0, later, "no request to the host starts after the block");
            assertEquals(List.of("source.test: a cf-mitigated header"), limits.blocked);
            assertEquals(RunStatus.COMPLETED, otherEnding.status(), otherEnding.causes()::toString);
            assertEquals(positions(30), engineCase.positions("other"));
        }
    }

    // six attempts allowed, three places, and a host that answers 500 every time: the retry budget of a host that has
    // not answered yet is a retry for each place, three, so the fourth attempt is the last, and the request fails
    // saying why, with the last refusal as its cause
    @Test
    @Timeout(60)
    void thatARetryTheBudgetRefusesFailsTheRequestSayingSo() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.configure("data.collector.http.attempts", "6")
                    .configure("data.collector.worker.threads", "3");
            Limits limits = new Limits();
            engineCase.listen(limits);
            engineCase.source().script(request -> Answer.text(500, "broken"));

            Ending ending = engineCase.run(documents("budget", "", "/docs/${id}"));

            assertEquals(RunStatus.FAILED, ending.status());
            assertEquals(List.of("GET /items", "GET /items", "GET /items", "GET /items"), engineCase.source().lines());
            assertTrue(ending.causes().getFirst().startsWith("IllegalStateException: No response received. The retry"
                    + " budget of the host is spent, or it blocked dc, so the request is not retried: "
                    + "https://source.test/items"), ending.causes()::toString);
            assertTrue(ending.causes().stream().anyMatch(cause -> cause.startsWith("HttpErrorException: ")
                    && cause.contains("[500]")), ending.causes()::toString);
            assertEquals(List.of("source.test"), limits.refused);
        }
    }

    // an HTML page to a request that accepts only JSON is a block too
    @Test
    @Timeout(60)
    void thatHtmlToAJsonRequestIsABlock() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.configure("data.collector.worker.threads", "2");
            engineCase.source().script(request -> "/docs/2".equals(request.path())
                    ? new Answer(200, "text/html", Capacity.CHALLENGE.getBytes(StandardCharsets.UTF_8), Duration.ZERO)
                    : listOrDocument(request, 10, Duration.ZERO));

            Ending ending = engineCase.run(documents("html", "header Accept = \"application/json\"",
                    "/docs/${id}"));

            assertEquals(RunStatus.FAILED, ending.status());
            assertTrue(ending.causes().stream().anyMatch(cause -> cause.startsWith("HostBlockedException: The host"
                    + " source.test blocked dc (HTML in response to a request that accepts only JSON or XML)")),
                    ending.causes()::toString);
        }
    }

    // the answer's Content-Type alone says it is HTML: its bytes do not look it, and the client gives header names in
    // lower case
    @Test
    @Timeout(60)
    void thatHtmlByItsContentTypeAloneIsABlock() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.configure("data.collector.worker.threads", "2");
            engineCase.source().script(request -> "/docs/2".equals(request.path())
                    ? new Answer(200, "text/html", "please wait".getBytes(StandardCharsets.UTF_8), Duration.ZERO)
                    : listOrDocument(request, 10, Duration.ZERO));

            Ending ending = engineCase.run(documents("htmltype", "header Accept = \"application/json\"",
                    "/docs/${id}"));

            assertEquals(RunStatus.FAILED, ending.status());
            assertTrue(ending.causes().stream().anyMatch(cause -> cause.startsWith("HostBlockedException: The host"
                    + " source.test blocked dc (HTML in response to a request that accepts only JSON or XML)")),
                    ending.causes()::toString);
        }
    }

    // two runs on one host, each with 60 documents answered in 20 ms, and at most 2 at once: while both run, each
    // gets its share, within 30 % of the other's
    @Test
    @Timeout(120)
    void thatTwoRunsOnOneHostShareItFairly() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.configure("data.collector.worker.threads", "8");
            engineCase.source().script(request -> request.path().endsWith("/items") ? Answer.json(items(60))
                    : Answer.json("{}").after(Duration.ofMillis(20)));
            String limit = limits("at most 2 at once");

            Run first = engineCase.start(documents("fair-a", limit, "/a/docs/${id}")
                    .replace("get list \"/items\"", "get list \"/a/items\""));
            Run second = engineCase.start(documents("fair-b", limit, "/b/docs/${id}")
                    .replace("get list \"/items\"", "get list \"/b/items\""));
            assertEquals(RunStatus.COMPLETED, first.awaitEnd().status());
            assertEquals(RunStatus.COMPLETED, second.awaitEnd().status());

            List<Received> a = documentRequests(engineCase, "/a/docs/");
            List<Received> b = documentRequests(engineCase, "/b/docs/");
            Instant from = later(a.getFirst().at(), b.getFirst().at());
            Instant to = earlier(a.getLast().at(), b.getLast().at());
            long ofA = a.stream().filter(request -> within(request, from, to)).count();
            long ofB = b.stream().filter(request -> within(request, from, to)).count();
            assertTrue(ofA + ofB >= 20, "both ran at once for a while: " + ofA + ", " + ofB);
            assertTrue(Math.min(ofA, ofB) >= 0.7 * Math.max(ofA, ofB), "a fair share each: " + ofA + ", " + ofB);
            assertTrue(engineCase.source().maxInFlight() <= 2, "two at once, the lists too: "
                    + engineCase.source().maxInFlight());
        }
    }

    static Instant later(Instant one, Instant other) {
        return one.isAfter(other) ? one : other;
    }

    static Instant earlier(Instant one, Instant other) {
        return one.isBefore(other) ? one : other;
    }

    static boolean within(Received request, Instant from, Instant to) {
        return !request.at().isBefore(from) && !request.at().isAfter(to);
    }

    // one at once, a login, and every document refused 401 with the first token: the documents wait for one place,
    // the login's requests take theirs, the renewal too, and the run completes; no place is held across a login
    @Test
    @Timeout(120)
    void thatOneAtOnceWithALoginAndA401RenewalCompletes() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.configure("data.collector.worker.threads", "6");
            AtomicInteger logins = new AtomicInteger();
            engineCase.source().script(request -> switch (request.path()) {
                case "/token" -> Answer.json("{\"access_token\": \"tok-" + logins.incrementAndGet() + "\"}");
                case "/items" -> Answer.json(items(12));
                default -> "Bearer tok-1".equals(request.header("X-Session"))
                        ? Answer.json(401, "{\"error\": \"expired\"}") : Answer.json("{}");
            });

            Ending ending = engineCase.run("""
                    specification LIMITED "one at once with a login" {
                      uses api 1, auth 1, jq 1
                      topic "login-one"
                      source "https://source.test" {
                        limits {
                          at most 1 at once
                        }
                      }

                      auth api {
                        post "https://source.test/token" {
                          body form "grant_type=client_credentials"
                          next token = jq '.access_token'
                        }
                        header X-Session = "Bearer ${token}"
                      }

                      get list "/items" {
                        items jq '.items[]' key jq '.id' {
                          store item
                          call doc(id = jq '.id')
                        }
                      }

                      get doc(id) "/docs/${id}" {
                        auth api
                        store doc
                      }
                    }
                    """);

            assertEquals(RunStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(1, engineCase.source().maxInFlight(), "one at once, the login's requests too");
            assertEquals(2, logins.get(), "one login, and one renewal");
            assertEquals(positions(12), engineCase.positions("login-one"));
        }
    }

    // a feed read five pages ahead, its items calling for their documents, one at once: pages and items take places
    // alike, and the run completes in order
    @Test
    @Timeout(120)
    void thatPagesReadAheadAndItemsShareOnePlace() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.configure("data.collector.worker.threads", "6");
            engineCase.settings().readAhead(5);
            engineCase.source().script(request -> {
                if (!request.path().equals("/pages")) {
                    return Answer.json("{}");
                }
                int page = Integer.parseInt(request.query("page"));
                if (page >= 8) {
                    return Answer.json("{\"items\": []}");
                }
                return Answer.json("{\"items\": [{\"id\": \"%d\"}, {\"id\": \"%d\"}, {\"id\": \"%d\"}], \"next\": %d}"
                        .formatted(3 * page + 1, 3 * page + 2, 3 * page + 3, page + 1));
            });

            Ending ending = engineCase.run("""
                    specification LIMITED "pages ahead, one at once" {
                      uses api 1, jq 1
                      topic "ahead"
                      source "https://source.test" {
                        limits {
                          at most 1 at once
                        }
                      }

                      feed pages "/pages?page=${page}" {
                        start page = 0
                        items jq '.items[]' key jq '.id' {
                          store item
                          call doc(id = jq '.id')
                        }
                        next page = jq '.next'
                      }

                      get doc(id) "/docs/${id}" {
                        store doc
                      }
                    }
                    """);

            assertEquals(RunStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(1, engineCase.source().maxInFlight());
            assertEquals(positions(24), engineCase.positions("ahead"));
        }
    }

    // the documents of a run, its list and its documents under its own path
    static String documentsAt(String topic, String source, String path) {
        return documents(topic, source, "/" + path + "/docs/${id}")
                .replace("get list \"/items\"", "get list \"/" + path + "/items\"");
    }

    // A long run meets two blocks of its host, which two other runs' challenges make: its work on the host ends at the
    // second, and it fails saying so. A run started after the first block meets only the second: it waits out its
    // cool-down and completes, and so does a run started after the first ended. The blocks are the host's, the count
    // is each run's own
    @Test
    @Timeout(120)
    void thatARunsLastBlockEndsItsOwnWorkOnTheHostAlone() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.configure("data.collector.worker.threads", "2")
                    .configure("data.collector.limits.block-cool-down", "PT0.5S")
                    .configure("data.collector.limits.wait-for-block", "true");
            Limits limits = new Limits();
            engineCase.listen(limits);
            engineCase.source().script(request -> switch (request.path()) {
                case "/a/items" -> Answer.json(items(400));
                case "/b/items", "/c/items" -> Answer.json(items(10));
                case "/t1/items", "/t2/items" -> Answer.json(items(1));
                case "/t1/docs/1", "/t2/docs/1" ->
                        new Answer(200, "text/html", Capacity.CHALLENGE.getBytes(StandardCharsets.UTF_8), Duration.ZERO);
                default -> Answer.json("{}").after(Duration.ofMillis(20));
            });
            engineCase.source().answerHeaders(request -> request.path().endsWith("/docs/1")
                    && request.path().startsWith("/t") ? Map.of("cf-mitigated", "challenge") : Map.of());

            Run a = engineCase.start(documentsAt("block-a", "", "a"));
            EngineCase.await(() -> documentRequests(engineCase, "/a/docs/").size() >= 5, "the long run works");
            assertEquals(RunStatus.FAILED, engineCase.run(documentsAt("block-t1", "", "t1")).status());
            assertEquals(1, limits.blocked.size(), "the first block");
            Run b = engineCase.start(documentsAt("block-b", "", "b"));
            EngineCase.await(() -> !documentRequests(engineCase, "/b/docs/").isEmpty(), "the block cooled down");
            assertEquals(RunStatus.FAILED, engineCase.run(documentsAt("block-t2", "", "t2")).status());
            Ending ofA = a.awaitEnd();
            Ending ofB = b.awaitEnd();

            assertEquals(RunStatus.FAILED, ofA.status());
            assertTrue(ofA.causes().stream().anyMatch(cause -> cause.equals("HostBlockedException: The host"
                    + " source.test blocked dc (a cf-mitigated header): its requests are not sent while the block "
                    + "is active, and it stays active for the rest of the run")), ofA.causes()::toString);
            assertTrue(documentRequests(engineCase, "/a/docs/").size() < 400, "the long run ended early");
            assertEquals(RunStatus.COMPLETED, ofB.status(), ofB.causes()::toString);
            assertEquals(positions(10), engineCase.positions("block-b"));

            Ending ofC = engineCase.run(documentsAt("block-c", "", "c"));
            assertEquals(RunStatus.COMPLETED, ofC.status(), ofC.causes()::toString);
            assertEquals(positions(10), engineCase.positions("block-c"));
            assertEquals(2, limits.blocked.size(), "two blocks: " + limits.blocked);
        }
    }

    // What a run declares, and its places, bind only while it runs: the first run on the host has one thread and
    // declares nothing, the second declares one at once; later runs with eight threads, declaring eight or nothing,
    // grow past one at once on the same gate
    @Test
    @Timeout(120)
    void thatWhatARunDeclaresNeverBindsALaterRun() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(request -> request.path().endsWith("/items") ? Answer.json(items(60))
                    : Answer.json("{}").after(Duration.ofMillis(20)));

            engineCase.configure("data.collector.worker.threads", "1");
            assertEquals(RunStatus.COMPLETED, engineCase.run(documentsAt("first", "", "first")).status());
            assertEquals(RunStatus.COMPLETED, engineCase.run(documentsAt("one", limits("at most 1 at once"), "one")).status());
            engineCase.configure("data.collector.worker.threads", "8");
            assertEquals(RunStatus.COMPLETED, engineCase.run(documentsAt("eight", limits("at most 8 at once"), "eight"))
                    .status());
            assertEquals(RunStatus.COMPLETED, engineCase.run(documentsAt("none", "", "none")).status());

            for (String path : List.of("/eight/docs/", "/none/docs/")) {
                int most = documentRequests(engineCase, path).stream().mapToInt(Received::inFlight).max().orElse(0);
                assertTrue(most >= 3, path + " grows past what the runs before declared: " + most);
            }
            assertEquals(1, documentRequests(engineCase, "/one/docs/").stream().mapToInt(Received::inFlight).max()
                    .orElse(0), "one at once while it ran");
        }
    }

    // A 401 to a request whose login was renewed for it is a refusal of the host: three runs, one after another, each
    // with one document that is answered 401 with every token, each fail; their three refusals are in one window of a
    // host that answered, a block. A 401 that renews the login is none: it is the login's expiry
    @Test
    @Timeout(120)
    void thatA401AfterTheLoginWasRenewedIsARefusal() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.configure("data.collector.worker.threads", "20");
            Limits limits = new Limits();
            engineCase.listen(limits);
            AtomicInteger logins = new AtomicInteger();
            engineCase.source().script(request -> switch (request.path()) {
                case "/token" -> Answer.json("{\"access_token\": \"tok-" + logins.incrementAndGet() + "\"}");
                case "/items" -> Answer.json(items(1));
                default -> Answer.json(401, "{\"error\": \"refused\"}");
            });
            String text = """
                    specification LIMITED "refused" {
                      uses api 1, auth 1, jq 1
                      topic "%s"
                      source "https://source.test"

                      auth api {
                        post "https://source.test/token" {
                          body form "grant_type=client_credentials"
                          next token = jq '.access_token'
                        }
                        header X-Session = "Bearer ${token}"
                      }

                      get list "/items" {
                        items jq '.items[]' key jq '.id' {
                          store item
                          call doc(id = jq '.id')
                        }
                      }

                      get doc(id) "/docs/${id}" {
                        auth api
                        store doc
                      }
                    }
                    """;

            for (int run = 1; run <= 3; run++) {
                assertEquals(RunStatus.FAILED, engineCase.run(text.formatted("refused-" + run)).status());
            }

            assertEquals(6, logins.get(), "each run logs in, and renews its login once");
            assertEquals(List.of("source.test: status 401"), limits.blocked, "the third refusal is a block");
        }
    }
}
