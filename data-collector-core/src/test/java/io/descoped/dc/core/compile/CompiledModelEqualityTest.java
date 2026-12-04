package io.descoped.dc.core.compile;

import io.descoped.dc.api.model.Call;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Items;
import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.model.Method;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Step;
import io.descoped.dc.api.model.Store;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.plan.Compilation;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.Plans;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.core.SpecificationSource;
import io.descoped.dc.core.lower.LoweredSpecification;
import io.descoped.dc.core.lower.Lowering;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The compile of the model gives the diagnostics today's path gives (the checks on the model, the lowering, the plan
 * and core's compile of the plan), for a corpus of models: every example, the faulty texts the tests of core, the
 * server and data-collector-dsl-model hold, and models a seeded generator breaks in one place each
 * ({@link ModelFaults}).
 * <p>
 * The diagnostics of the checks and of the limits are the same in every part: code, severity, message, address, field
 * and order. Those of the texts and queries ({@code expression.*}, {@code query.*}) have the same code, severity,
 * message and range, and name the same function, with two differences, each named here:
 * <ul>
 *   <li>{@link #ADDRESS}: their address and field are in the model's terms (the part of the model that holds the text)
 *       where today's are in the terms of the nodes, along the call path; a header or a variable of the specification
 *       has no address on both, and the same field;</li>
 *   <li>{@link #ONCE}: a fault today's path reports more than once, at each node the lowering makes of one part of the
 *       model (the split and the key of items, the when query of an accept for each code and value), is reported
 *       once.</li>
 * </ul>
 */
class CompiledModelEqualityTest {

    /**
     * The difference of the address and the field of a diagnostic of a text or a query.
     */
    static final String ADDRESS = "the address and field of a text or query in the model's terms";

    /**
     * The difference of a fault today's path reports more than once.
     */
    static final String ONCE = "a fault reported once";

    private static final long SEED = 20261204L;
    private static final int GENERATED = 400;

    private static final List<String> FAULTY_TEXTS = List.of(
            // SpecificationCheckTest: a warning of the checks and an error of the compile; a call of nothing
            """
                    specification checked "a warning and an error" {
                      topic "checked"

                      get list "http://localhost/list?from=${}" {
                      }

                      get unused "http://localhost/unused" {
                      }
                    }
                    """,
            """
                    specification refused "a call of nothing" {
                      topic "refused"

                      get list "http://localhost/list?from=${}" {
                        call missing()
                      }
                    }
                    """,
            // SpecificationAnswerTest: a wrong expression in a nested step, a wrong query, two errors in one step
            """
                    specification wrong-nested-expression "a specification" {
                      topic "wrong-nested-expression"

                      paginate loop {
                        cursor from = more
                        until more is null
                        call page()
                      }

                      get page "http://localhost/list?from=${from}" {
                        items jq '.items[]' key jq '.id' {
                          store "${id +}"
                        }
                        next more = jq '.next'
                      }
                    }
                    """,
            """
                    specification wrong-query "a specification" {
                      topic "wrong-query"

                      get list "http://localhost/list" {
                        items jq '.[' key jq '.id' {
                          store entry
                        }
                      }
                    }
                    """,
            """
                    specification two-errors "a specification" {
                      topic "two-errors"

                      get list "http://localhost/list?from=${}" {
                        header Accept = "${a +}"
                      }
                    }
                    """);

    // today's path: the checks and the lowering, then the plan, then core's compile of the plan
    static List<Diagnostic> today(Specification model) {
        LoweredSpecification lowered = Lowering.lower(model);
        if (lowered.hasErrors()) {
            return lowered.diagnostics();
        }
        List<Diagnostic> diagnostics = new ArrayList<>(lowered.diagnostics());
        Compilation compilation = Plans.compile(lowered.specification());
        diagnostics.addAll(compilation.diagnostics());
        if (!compilation.hasErrors()) {
            diagnostics.addAll(CompiledPlan.compile(compilation.plan()).diagnostics());
        }
        return diagnostics;
    }

    private static boolean isOfAText(Diagnostic diagnostic) {
        return diagnostic.code().startsWith("expression.") || diagnostic.code().startsWith("query.");
    }

    // a diagnostic of a text or a query, without its address and field: the function it is in, or the field of a
    // part of the specification
    record Seen(Diagnostic.Severity severity, String code, String message, Diagnostic.Range range, String where) {
    }

    private static Seen seen(Diagnostic diagnostic, boolean lastFunction) {
        if (diagnostic.address() == null) {
            return new Seen(diagnostic.severity(), diagnostic.code(), diagnostic.message(), diagnostic.range(),
                    "field " + diagnostic.field());
        }
        String function = null;
        for (StepAddress.Segment segment : diagnostic.address().segments()) {
            if (segment instanceof StepAddress.Function(String id) && (lastFunction || function == null)) {
                function = id;
            }
        }
        return new Seen(diagnostic.severity(), diagnostic.code(), diagnostic.message(), diagnostic.range(),
                "function " + function);
    }

    /**
     * One case of the corpus: compares the two paths, and gives the differences it names.
     *
     * @param name  the case
     * @param model the model
     * @param codes every code either path gave, added to
     * @return the named differences the case has
     */
    static Set<String> compare(String name, Specification model, Set<String> codes) {
        List<Diagnostic> today = today(model);
        List<Diagnostic> now = CompiledModel.compile(model).diagnostics();
        today.forEach(diagnostic -> codes.add(diagnostic.code()));
        now.forEach(diagnostic -> codes.add(diagnostic.code()));
        assertTrue(today.stream().noneMatch(diagnostic -> diagnostic.code().startsWith("plan.")
                || diagnostic.code().startsWith("specification.") || diagnostic.code().startsWith("execute.")),
                () -> name + ": today's plan found what the checks did not: " + today);

        assertEquals(today.stream().filter(diagnostic -> !isOfAText(diagnostic)).toList(),
                now.stream().filter(diagnostic -> !isOfAText(diagnostic)).toList(),
                () -> name + ": the checks and the limits");
        List<Seen> todayTexts = today.stream().filter(CompiledModelEqualityTest::isOfAText)
                .map(diagnostic -> seen(diagnostic, true)).toList();
        List<Seen> nowTexts = now.stream().filter(CompiledModelEqualityTest::isOfAText)
                .map(diagnostic -> seen(diagnostic, false)).toList();
        assertEquals(new HashSet<>(todayTexts), new HashSet<>(nowTexts), () -> name + ": the texts and queries");
        assertEquals(new HashSet<>(nowTexts).size(), nowTexts.size(), () -> name + ": each reported once");

        Set<String> differences = new LinkedHashSet<>();
        if (!nowTexts.isEmpty()) {
            differences.add(ADDRESS);
        }
        if (todayTexts.size() != nowTexts.size()) {
            differences.add(ONCE);
        }
        return differences;
    }

    // the cases: the examples, the faulty texts, the texts of data-collector-dsl-model's diagnostics that read into a
    // model, and the generated faults
    static Map<String, Specification> corpus() throws IOException {
        Map<String, Specification> corpus = new LinkedHashMap<>();
        List<Path> documents = SpecificationSource.documents();
        documents.forEach(document -> corpus.put(document.getFileName().toString(),
                SpecificationSource.model(document)));
        for (int i = 0; i < FAULTY_TEXTS.size(); i++) {
            corpus.put("faulty text " + i, read(FAULTY_TEXTS.get(i)));
        }
        Path diagnostics = SpecificationSource.EXAMPLES.getParent().getParent()
                .resolve("data-collector-dsl-model/src/test/resources/diagnostics");
        try (Stream<Path> files = Files.list(diagnostics)) {
            for (Path file : files.filter(each -> each.toString().endsWith(".dc")).sorted().toList()) {
                ReadResult read = SpecificationReader.read(file.getFileName().toString(), Files.readString(file));
                if (!read.hasErrors()) {
                    corpus.put(file.getFileName().toString(), read.specification());
                }
            }
        }
        generated(documents, corpus);
        return corpus;
    }

    private static void generated(List<Path> documents, Map<String, Specification> corpus) {
        Random random = new Random(SEED);
        ModelFaults.Kind[] kinds = ModelFaults.Kind.values();
        int made = 0;
        while (made < GENERATED) {
            Path document = documents.get(random.nextInt(documents.size()));
            Specification model = SpecificationSource.model(document);
            ModelFaults.Kind kind = kinds[random.nextInt(kinds.length)];
            int sites = ModelFaults.sites(model, kind);
            if (sites > 0) {
                int site = random.nextInt(sites);
                corpus.put("generated " + made + ": " + document.getFileName() + " " + kind + " " + site,
                        ModelFaults.fault(model, kind, site, random));
                made++;
            }
        }
    }

    private static Specification read(String text) {
        ReadResult read = SpecificationReader.read("faulty.dc", text);
        assertEquals(List.of(), read.diagnostics());
        return read.specification();
    }

    @Test
    void theCompileOfTheModelGivesTodaysDiagnosticsWithTheNamedDifferences() throws IOException {
        Map<String, Specification> corpus = corpus();
        Set<String> codes = new TreeSet<>();
        Map<String, Integer> differences = new LinkedHashMap<>();
        corpus.forEach((name, model) -> compare(name, model, codes)
                .forEach(difference -> differences.merge(difference, 1, Integer::sum)));

        assertTrue(corpus.size() >= 300, "the corpus has " + corpus.size() + " cases");
        assertEquals(Set.of(ADDRESS, ONCE), differences.keySet(), "the differences: " + differences);
        // the corpus finds every limit, and every kind of text and query that does not compile
        assertTrue(codes.containsAll(List.of(LimitCodes.UNKNOWN_LANGUAGE, LimitCodes.INPUT_NOT_TAKEN,
                LimitCodes.INPUT_MISSING, LimitCodes.BINDINGS_NOT_TAKEN, LimitCodes.BODY_NOT_SENT,
                LimitCodes.RETRY_NOT_TAKEN, LimitCodes.UNKNOWN_STATUS, LimitCodes.UNKNOWN_CHARSET,
                LimitCodes.OUT_OF_RANGE, LimitCodes.RESERVED_NAME)), () -> "the codes found: " + codes);
        assertTrue(codes.containsAll(List.of("expression.syntax", "expression.unterminated", "query.syntax",
                "query.template", "query.binding-name", "query.binding-out-of-scope", "check.unknown-function",
                "check.unreachable-function")), () -> "the codes found: " + codes);
    }

    // functions that each call the next twice: the checks follow every call path and find it within their bound; today's
    // plan expands each function at every place that calls it, into more steps than a plan may have, and refuses it. The
    // compile of the model compiles each function once
    @Test
    void aModelWhosePlanWouldBeTooLargeIsCompiled() {
        Map<String, Function> functions = new LinkedHashMap<>();
        int depth = 14;
        for (int i = 0; i < depth; i++) {
            // the items step is a few steps of the checks, and many nodes of the plan
            List<Step> steps = new ArrayList<>(List.of(new Items(new LanguageQuery("jq", ".items[]", null, Map.of()),
                    new LanguageQuery("jq", ".id", null, Map.of()), Map.of(),
                    List.of(new Store(new Template("entry"), Map.of())))));
            if (i + 1 < depth) {
                steps.add(new Call("f" + (i + 1), Map.of(), List.of()));
                steps.add(new Call("f" + (i + 1), Map.of(), List.of()));
            }
            functions.put("f" + i, new Request("f" + i, Method.GET, new Template("http://localhost/" + i), Map.of(),
                    null, null, List.of(), steps));
        }
        Specification model = new Specification("wide", "calls that fan out", "wide", null, Map.of(), Map.of(), null,
                List.of(), functions, "f0");

        assertEquals(List.of(Plans.TOO_LARGE), today(model).stream().map(Diagnostic::code).toList());
        CompiledModel compiled = CompiledModel.compile(model);
        assertEquals(List.of(), compiled.diagnostics());
        assertEquals(depth + 1, compiled.texts().templateTexts().size(), "each function's URL and the key once");
    }

    @Test
    void aFaultTodaysPathReportsAtEachNodeOfAPartIsReportedOnce() {
        Specification model = read("""
                specification once "a query reported once" {
                  topic "once"

                  get list "http://localhost/list" {
                    items jq '.[' key jq '.id' {
                      store entry
                    }
                  }
                }
                """);

        List<Diagnostic> today = today(model);
        List<Diagnostic> now = CompiledModel.compile(model).diagnostics();

        // today: the split of the Sequence and of the Parallel the lowering makes of the items
        assertEquals(List.of("query.syntax", "query.syntax"), today.stream().map(Diagnostic::code).toList());
        assertEquals(List.of("query.syntax"), now.stream().map(Diagnostic::code).toList());
        assertEquals(StepAddress.of("list").step("steps", 0).part("split"), now.getFirst().address());
        assertEquals("text", now.getFirst().field());
        assertEquals(Set.of(ADDRESS, ONCE), compare("once", model, new HashSet<>()));
    }
}
