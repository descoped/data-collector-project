package io.descoped.dc.core;

import io.descoped.dc.core.CaseFault.Kind;
import io.descoped.dc.core.CaseRunner.CaseOutcome;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The comparison of the engines: several hundred made-up cases ({@link CaseGenerator}), each run on today's engine
 * (the nodes the lowering makes of the model, run by {@code NodeEngineRun}) and on the engine that runs the model,
 * one after the other in one JVM. What a caller sees must be the same: the stream and its pages, how the run ended,
 * the requests the source got, and the stream after the resume. A case that differs is made as small as it can be
 * ({@link CaseShrinker}), and the failure shows its seed and number, the text of its specification, the script of
 * its source and both outcomes; {@code -Dcomparison.seed=... -Dcomparison.case=...} runs it again alone, and
 * {@code -Dcomparison.seed=... -Dcomparison.cases=...} runs more cases. Every case also keeps the guarantees of
 * {@link StreamGuarantees} on each engine.
 * <p>
 * Both engines in one JVM: the development switch {@code dc.engine} is a system property that the worker's builder
 * reads when it builds a worker from a model. The test sets it around the runs of each engine, and puts back what it
 * was. Surefire runs core's test classes one at a time, in one JVM and on one thread (neither the POM nor a
 * {@code junit-platform.properties} turns on parallel runs), as every engine test that scripts the shared source must:
 * no other test builds a worker while the switch is set here.
 * <p>
 * What is compared, by the kind of fault of the first run. The evidence is the probe below
 * ({@link #thatEachEngineGivesOneOutcomeForAKindOfFault()}): 40 cases of each kind, each run 10 times on each engine,
 * with the processors of a laptop and with 1, 2 and 4 ({@code -XX:ActiveProcessorCount}).
 * <ul>
 * <li>No fault, and the faults the run completes with (a status {@code accept} takes, a {@code retry while} that ends
 * in success, an entry limit): today's engine gave one outcome every time, so the engines must be equal in all: the
 * end, the stream with its manifests, the pages and the requests.</li>
 * <li>The faults that fail the run (a refused status of a page, a document or a nested fetch, a {@code retry while}
 * that ends in a refusal, a body that is not a document, a page without its items field, an entry without its key,
 * every document of a page refused, a refused publish): today's engine gave one stream every time, but the engine
 * that runs the model cancels everything at once when the run fails, and the items in flight then are not published
 * (X23 in docs/new-engine.md): its stream varied from run to run for an item that failed. So the engines must end
 * alike and fail with the same failure, and the stream of the engine that runs the model must be a prefix of today's
 * (X23: it may stop earlier, never later or elsewhere); each engine keeps the guarantees. The failure is compared
 * without the {@code CompletionException} around it, which today's engine puts around a failure now and then outside
 * a paginate too (D6, E10). Four parts depend on timing on both engines, and are compared by the guarantees alone:
 * <ul>
 * <li>When every document of a page is refused, which one ends the run varied on both engines, and the message of the
 * {@code NullPointerException} of an entry without its key varied on today's engine: only the classes of the failure
 * are compared.</li>
 * <li>A refused publish is met by the thread that releases the position, and a thread that releases after it fails
 * with "Nothing more is released", the refusal as its cause: which of them ends the run varied on both engines (case
 * 209 of seed 7 on today's engine, case 232 of seed 13 on the engine that runs the model, once in 30 runs): only the
 * refusal, the innermost cause, is compared.</li>
 * <li>An entry without its key fails the run when it stores; with more than one thread, whether the entries before it
 * are published first is a race (the pin of A19, {@code StorePinsTest.thatAnItemWithoutAKeyFailsTheRun}, runs on one
 * thread for this reason). Case 819 of seed 10 published nothing on today's engine in 30 runs, and position 1 or
 * nothing on the engine that runs the model: with more than one thread the streams are not compared.</li>
 * <li>The pages of a failed run: a page whose entries are all published is kept when the paginate sees it complete
 * before the failure ends the run. That is a race on both engines: a feed walked by position, two pages of one entry
 * each, the publish of position 2 refused, kept the page at 1 on neither engine in a run of each, and on both when
 * the second page was answered half a second later; case 309 of seed 4 kept the page at 5 on the engine that runs
 * the model and not on today's, every time in 30 runs each, and in a later run today's engine kept it too. The pages
 * are not compared.</li>
 * </ul>
 * The requests of a failed run are not compared: today's engine still sends the requests of what is queued (X23,
 * D8), and the engine that runs the model aborts the attempts in flight (X15).</li>
 * <li>A stop: today's engine itself gave different streams from run to run (6 of 40 cases, with any number of
 * processors), as did the engine that runs the model: each engine keeps the guarantees, and each ends stopped, or
 * completed when the stop came after its last write.</li>
 * <li>The resume: after first runs that gave the same stream and pages, the resumes must be equal in all; after
 * others, each engine's resume must complete the stream (the guarantees).</li>
 * </ul>
 */
@ExtendWith(TestServerExtension.class)
class EngineComparisonTest {

    static final String NODES = "nodes";
    static final String MODEL = "model";
    private static final String COMPLETION = "CompletionException:";
    private static final String PROBE = "comparison.probe";
    private static final String THE_RUN_WITH_THE_FAULT = "the run with the fault";

    @Inject
    TestServer testServer;

    /**
     * How the first run of a kind of fault is compared.
     */
    enum Rule {
        EQUAL, FAILED, STOPPED
    }

    static Rule rule(Kind kind) {
        return switch (kind) {
            case NONE, ACCEPTED_STATUS, RETRIED_TO_SUCCESS, ENTRY_LIMIT -> Rule.EQUAL;
            case STOP -> Rule.STOPPED;
            default -> Rule.FAILED;
        };
    }

    // a run on one engine: the switch is set while it runs, and put back after
    interface OnEngine<T> {
        T run() throws InterruptedException;
    }

    static <T> T onEngine(String engine, OnEngine<T> run) throws InterruptedException {
        String before = System.getProperty(CaseRunner.ENGINE);
        System.setProperty(CaseRunner.ENGINE, engine);
        try {
            return run.run();
        } finally {
            if (before == null) {
                System.clearProperty(CaseRunner.ENGINE);
            } else {
                System.setProperty(CaseRunner.ENGINE, before);
            }
        }
    }

    // a case on both engines
    record Compared(GeneratedCase generated, CaseOutcome today, CaseOutcome model, List<String> differences) {

        String message() {
            return generated + " differs:\n  " + String.join("\n  ", differences) + "\n" + generated.describe()
                    + "\ntoday's engine:\n" + today + "\nthe engine that runs the model:\n" + model;
        }
    }

    Compared compare(CaseRunner runner, GeneratedCase generated) throws InterruptedException {
        CaseOutcome today = onEngine(NODES, () -> runner.run(generated));
        CaseOutcome model = onEngine(MODEL, () -> runner.run(generated));
        List<String> differences = differences(generated, today, model);
        StreamGuarantees.broken(generated, today).forEach(broken -> differences.add("today's engine: " + broken));
        StreamGuarantees.broken(generated, model).forEach(broken -> differences.add("the engine that runs the model: " + broken));
        return new Compared(generated, today, model, differences);
    }

    /**
     * Where the outcomes of a case on both engines differ, by the rules of the class's comment.
     *
     * @param generated the case
     * @param today     the outcome on today's engine
     * @param model     the outcome on the engine that runs the model
     * @return the differences, empty when there is none
     */
    static List<String> differences(GeneratedCase generated, CaseOutcome today, CaseOutcome model) {
        List<String> differences = new ArrayList<>();
        equal(differences, generated.fault().any() ? "the run without the fault" : "the run", today.plain(), model.plain());
        if (!generated.fault().any()) {
            return differences;
        }
        CaseRun first = today.first();
        CaseRun other = model.first();
        switch (rule(generated.fault().kind())) {
            case EQUAL -> equal(differences, THE_RUN_WITH_THE_FAULT, first, other);
            case FAILED -> failed(differences, generated, first, other);
            case STOPPED -> stopped(differences, first, other);
        }
        if (first.stream().equals(other.stream()) && first.pages().equals(other.pages())) {
            equal(differences, "the resume", today.resume(), model.resume());
        }
        return differences;
    }

    // equal in all: the end, the failure, the stream, the pages and the requests
    private static void equal(List<String> differences, String run, CaseRun today, CaseRun model) {
        check(differences, today.end().equals(model.end()), run + ": the end");
        check(differences, unwrapped(today.causes()).equals(unwrapped(model.causes())), run + ": the failure");
        check(differences, today.stream().equals(model.stream()), run + ": the stream");
        check(differences, today.pages().equals(model.pages()), run + ": the pages");
        check(differences, today.requests().equals(model.requests()), run + ": the requests");
    }

    // a failed run: the same end and failure, and the stream and pages of the engine that runs the model a prefix of
    // today's (X23)
    private static void failed(List<String> differences, GeneratedCase generated, CaseRun today, CaseRun model) {
        Kind kind = generated.fault().kind();
        check(differences, today.end().equals(model.end()), THE_RUN_WITH_THE_FAULT + ": the end");
        check(differences, failure(kind, today.causes()).equals(failure(kind, model.causes())),
                THE_RUN_WITH_THE_FAULT + ": the failure");
        boolean timed = kind == Kind.ITEM_WITHOUT_KEY && generated.shape().threads() != 1;
        check(differences, timed || isPrefix(model.stream(), today.stream()),
                THE_RUN_WITH_THE_FAULT + ": the stream of the engine that runs the model is a prefix of today's (X23)");
    }

    // the failure as it is compared after a kind of fault: see the class's comment
    private static List<String> failure(Kind kind, List<String> causes) {
        return switch (kind) {
            case PAGE_OF_FAILURES, ITEM_WITHOUT_KEY -> classes(causes);
            case STORE_REFUSES -> causes.isEmpty() ? causes : List.of(causes.getLast());
            default -> unwrapped(causes);
        };
    }

    // a stopped run: each ends stopped, or completed when the stop came after its last write
    private static void stopped(List<String> differences, CaseRun today, CaseRun model) {
        Set<String> ends = Set.of(CaseRun.CANCELED, CaseRun.COMPLETED);
        check(differences, ends.contains(today.end()) && ends.contains(model.end()),
                THE_RUN_WITH_THE_FAULT + ": each ends stopped or completed");
    }

    private static <T> boolean isPrefix(List<T> shorter, List<T> longer) {
        return shorter.size() <= longer.size() && longer.subList(0, shorter.size()).equals(shorter);
    }

    // the failure without the CompletionException around it (D6, E10)
    static List<String> unwrapped(List<String> causes) {
        return causes.stream().filter(cause -> !cause.startsWith(COMPLETION)).toList();
    }

    private static List<String> classes(List<String> causes) {
        return unwrapped(causes).stream().map(cause -> cause.substring(0, cause.indexOf(':'))).toList();
    }

    private static void check(List<String> differences, boolean holds, String what) {
        if (!holds) {
            differences.add(what);
        }
    }

    @Test
    @DisabledIfSystemProperty(named = PROBE, matches = ".+")
    @Timeout(value = 60, unit = TimeUnit.MINUTES)
    void thatBothEnginesGiveACallerTheSameOutcome() throws InterruptedException {
        CaseRunner runner = new CaseRunner(testServer);
        CaseCoverage coverage = new CaseCoverage();
        List<Compared> differing = new ArrayList<>();
        long seed = CaseGenerator.seed();
        for (int number : CaseGenerator.numbers()) {
            GeneratedCase generated = CaseGenerator.generate(seed, number);
            coverage.count(generated);
            Compared compared = compare(runner, generated);
            if (!compared.differences().isEmpty()) {
                differing.add(compared);
            }
            if (CaseGenerator.numbers().size() == 1) {
                System.out.println(generated.describe() + "\ntoday's engine:\n" + compared.today()
                        + "\nthe engine that runs the model:\n" + compared.model());
            }
        }
        if (!differing.isEmpty()) {
            fail(smallest(runner, differing));
        }
        if (CaseGenerator.coversTheDefault()) {
            assertEquals(List.of(), coverage.missing(), "the cases cover every shape and every kind of fault: " + coverage.counts());
        }
    }

    // the message of the first case that differs, made as small as it can be, and the numbers of the others
    private String smallest(CaseRunner runner, List<Compared> differing) {
        Compared first = differing.getFirst();
        GeneratedCase smallest = CaseShrinker.shrink(first.generated(), candidate -> {
            try {
                return !compare(runner, candidate).differences().isEmpty();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        });
        String message;
        try {
            Compared again = compare(runner, smallest);
            message = again.differences().isEmpty() ? first.message() : again.message();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            message = first.message();
        }
        return differing.size() + " cases differ: " + differing.stream().map(compared -> compared.generated().number()).toList()
                + differing.stream().map(compared -> "\n  " + compared.generated() + ": " + compared.differences())
                .collect(Collectors.joining()) + "\nthe first, made smaller:\n" + message;
    }

    /**
     * The probe that decides, for each kind of fault, whether the engines are compared for equality or each for the
     * guarantees: it runs the first run of the first cases of each kind many times on one engine and counts the cases
     * whose outcome varied. It runs only on request: {@code -Dcomparison.probe=<runs>}, with
     * {@code -Dcomparison.probe.cases=<cases of each kind>} and {@code -Dcomparison.probe.engine=nodes|model}.
     */
    @Test
    @EnabledIfSystemProperty(named = PROBE, matches = "[0-9]+")
    @Timeout(value = 60, unit = TimeUnit.MINUTES)
    void thatEachEngineGivesOneOutcomeForAKindOfFault() throws InterruptedException {
        int runs = Integer.getInteger(PROBE);
        int perKind = Integer.getInteger("comparison.probe.cases", 40);
        String engine = System.getProperty("comparison.probe.engine", NODES);
        CaseRunner runner = new CaseRunner(testServer);
        Map<Kind, int[]> table = new EnumMap<>(Kind.class);
        if (Integer.getInteger(CaseGenerator.CASE_PROPERTY) != null) {
            GeneratedCase only = CaseGenerator.generate(CaseGenerator.seed(), Integer.getInteger(CaseGenerator.CASE_PROPERTY));
            int[] row = new int[4];
            probe(runner, engine, only, runs, row);
            System.out.println("PROBE " + engine + " " + only + ": " + runs + " runs; varied: stream " + row[1]
                    + ", pages " + row[2] + ", end " + row[3]);
            assertTrue(runs > 0, "the case is run at least once");
            return;
        }
        for (int number = 0; number < 100_000 && !full(table, perKind); number++) {
            GeneratedCase generated = CaseGenerator.generate(CaseGenerator.seed(), number);
            int[] row = table.computeIfAbsent(generated.fault().kind(), kind -> new int[4]);
            if (generated.fault().any() && row[0] < perKind) {
                row[0]++;
                probe(runner, engine, generated, runs, row);
            }
        }
        table.remove(Kind.NONE);
        table.forEach((kind, row) -> System.out.println("PROBE " + engine + " " + kind + ": " + row[0] + " cases, "
                + runs + " runs each; the stream varied in " + row[1] + ", the pages in " + row[2] + ", the end in " + row[3]));
        assertTrue(table.values().stream().allMatch(row -> row[0] == perKind), "every kind of fault is probed");
    }

    private static boolean full(Map<Kind, int[]> table, int perKind) {
        return table.size() == Kind.values().length
                && table.entrySet().stream().allMatch(entry -> entry.getKey() == Kind.NONE || entry.getValue()[0] >= perKind);
    }

    private static void probe(CaseRunner runner, String engine, GeneratedCase generated, int runs, int[] row)
            throws InterruptedException {
        Set<String> streams = new HashSet<>();
        Set<String> pages = new HashSet<>();
        Set<String> ends = new TreeSet<>();
        for (int run = 0; run < runs; run++) {
            CaseRun result = onEngine(engine, () -> runner.first(generated));
            streams.add(result.stream().toString());
            pages.add(result.pages().toString());
            ends.add(result.end() + " " + unwrapped(result.causes()));
        }
        row[1] += streams.size() > 1 ? 1 : 0;
        row[2] += pages.size() > 1 ? 1 : 0;
        row[3] += ends.size() > 1 ? 1 : 0;
        if (streams.size() > 1 || pages.size() > 1 || ends.size() > 1) {
            System.out.println("PROBE-CASE " + engine + " " + generated + " varied: " + ends + " " + streams + " " + pages);
        }
    }
}
