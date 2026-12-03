package io.descoped.dc.core.el;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.api.plan.Plans;
import io.descoped.dc.core.compile.CompiledPlan;
import io.descoped.dc.core.executor.Worker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static io.descoped.dc.api.Builders.addContent;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.eval;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.nextPage;
import static io.descoped.dc.api.Builders.paginate;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.sequence;
import static io.descoped.dc.api.Builders.whenExpressionIsTrue;
import static io.descoped.dc.api.Builders.whenVariableIsNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The table of compiled texts of a run: each text of a specification compiled once, shared by the threads of a run and
 * by the runs of one specification; a text that holds an expression that is not valid refuses the specification when
 * the worker is built, with a diagnostic at the step's address and the field.
 */
class CompiledTextsTest {

    static final String URL = "https://api.example.test/items?page=${fromPage}&pageSize=${pageSize}";
    static final String START_URL = "https://api.example.test/start";

    // the function items is executed from two places, and ${position} is the position of addContent and of publish
    static Specification specification() {
        return Specification.start("TEXTS", "compiled texts", "start")
                .configure(context()
                        .topic("texts")
                        .variable("pageSize", "10")
                        .variable("first", "${cast.toLong(pageSize) + 1}"))
                .function(get("start")
                        .url(START_URL)
                        .pipe(execute("loop"))
                        .pipe(execute("items")))
                .function(paginate("loop")
                        .variable("fromPage", "${nextPage}")
                        .iterate(execute("items"))
                        .until(whenVariableIsNull("nextPage")))
                .function(get("items")
                        .url(URL)
                        .header("x-page-size", "${pageSize}")
                        .pipe(sequence(jqpath(".items[]")).expected(jqpath(".id")))
                        .pipe(parallel(jqpath(".items[]"))
                                .variable("position", jqpath(".id"))
                                .pipe(addContent("${position}", "entry"))
                                .pipe(publish("${position}")))
                        .pipe(nextPage().output("nextPage", jqpath(".next")))
                        .returnVariables("nextPage"))
                .end();
    }

    static CompiledTexts texts(Specification specification) {
        CompiledPlan compiled = CompiledPlan.compile(Plans.compile(specification).orElseThrow());
        assertEquals(List.of(), compiled.diagnostics());
        return compiled.texts();
    }

    // the diagnostics a worker's build refuses a specification with
    static List<Diagnostic> refused(SpecificationBuilder specification) {
        Specification built = specification.end();
        Worker.WorkerBuilder builder = Worker.newBuilder().specification(built);
        return assertThrows(PlanException.class, builder::build).diagnostics();
    }

    // a specification whose start function is the function start
    static SpecificationBuilder start() {
        return Specification.start("BROKEN", "a broken expression", "start").configure(context().topic("broken"));
    }

    @Test
    void thatTheTableHoldsEachTextOfASpecificationOnce() {
        CompiledTexts texts = texts(specification());

        assertEquals(Set.of(START_URL, URL, "${pageSize}", "entry", "nextPage"), texts.templateTexts(),
                "the URLs, the header, the content key, the until variable; a query's text is not a template");
        assertEquals(Set.of("${position}", "${nextPage}", "10", "${cast.toLong(pageSize) + 1}"),
                texts.expressionTexts(), "the position, the paginate's variable, the specification's variables");

        assertSame(texts.template(URL), texts.template(URL));
        assertSame(texts.expression("${position}"), texts.expression("${position}"));
        // a text the table does not hold is compiled each time and not kept
        assertNotSame(texts.template("${pageSize}-x"), texts.template("${pageSize}-x"));
        assertEquals(5, texts.templateTexts().size());
    }

    // a variable given to the worker is a value, never evaluated: its text is not looked at, and the worker is built
    // with a text that would not parse as an expression
    @Test
    void thatAVariableGivenToTheWorkerIsNeverCompiled() {
        Worker worker = Worker.newBuilder()
                .specification(specification())
                .variable("password", "pa${ss +}word")
                .build();

        CompiledTexts texts = worker.context().services().get(CompiledTexts.class);
        assertEquals(texts(specification()).templateTexts(), texts.templateTexts());
        assertEquals(texts(specification()).expressionTexts(), texts.expressionTexts());
    }

    // the threads of two runs evaluate one compiled template at once, each in its own scope; two workers of one
    // specification run at once end to end in SharedSpecificationTest
    @Test
    @Timeout(60)
    void thatTheThreadsOfTwoRunsEvaluateOneCompiledTextAtOnce() throws Exception {
        CompiledTexts texts = texts(specification());
        CompiledTemplate url = texts.template(URL);
        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<List<String>>> results = new ArrayList<>();
            for (int thread = 0; thread < threads; thread++) {
                String pageSize = String.valueOf(thread);
                results.add(pool.submit(() -> {
                    start.await();
                    List<String> filled = new ArrayList<>();
                    for (int page = 0; page < 1000; page++) {
                        ExecutionContext context = new ExecutionContext.Builder()
                                .variables(Map.of("fromPage", page, "pageSize", pageSize))
                                .build();
                        filled.add(url.text(ExpressionScope.of(context), "url"));
                    }
                    return filled;
                }));
            }
            start.countDown();
            for (int thread = 0; thread < threads; thread++) {
                List<String> filled = results.get(thread).get();
                for (int page = 0; page < 1000; page++) {
                    assertEquals("https://api.example.test/items?page=" + page + "&pageSize=" + thread, filled.get(page));
                }
            }
        }
    }

    // the URL of the start function does not parse: the worker is not built; the diagnostic names the step, the field,
    // and the + in the URL that lacks its operand, as JEXL found it at line 1, column 19 of the expression
    @Test
    void thatABrokenExpressionRefusesTheSpecificationWhenTheWorkerIsBuilt() {
        String url = "https://api.example.test/${cast.toLong(page) +}";
        List<Diagnostic> diagnostics = refused(start().function(get("start").url(url)));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        Diagnostic diagnostic = diagnostics.getFirst();
        assertEquals(Diagnostic.Severity.ERROR, diagnostic.severity());
        assertEquals("expression.syntax", diagnostic.code());
        assertEquals("start", diagnostic.address().toString());
        assertEquals("url", diagnostic.field());
        assertEquals(new Diagnostic.Range(45, 46), diagnostic.range());
        assertEquals('+', url.charAt(diagnostic.range().start()));
        assertEquals("The expression ${cast.toLong(page) +} does not parse: parsing error in '+', at line 1, column 19"
                + " of the expression", diagnostic.message());
        assertNull(diagnostic.origin());
    }

    @Test
    void thatAWrongHeaderValueIsOneDiagnosticWithItsHeader() {
        List<Diagnostic> diagnostics = refused(start().function(get("start")
                .url(START_URL)
                .header("Accept", "application/json")
                .header("x-page-size", "${pageSize")));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        assertEquals("expression.unterminated", diagnostics.getFirst().code());
        assertEquals("start", diagnostics.getFirst().address().toString());
        assertEquals("headers[x-page-size]", diagnostics.getFirst().field());
        assertEquals(new Diagnostic.Range(0, 10), diagnostics.getFirst().range());
        assertEquals("The expression that starts at offset 0 is not closed: it has no closing brace", diagnostics.getFirst().message());
    }

    @Test
    void thatAWrongStateKeyIsOneDiagnosticWithItsKey() {
        List<Diagnostic> diagnostics = refused(start().function(get("start")
                .url(START_URL)
                .pipe(addContent("${position}", "entry").storeState("${a +}", "value"))));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        assertEquals("start#0", diagnostics.getFirst().address().toString());
        assertEquals("state[${a +}]", diagnostics.getFirst().field());
        assertEquals(new Diagnostic.Range(4, 5), diagnostics.getFirst().range());
    }

    // a variable of the specification has no step
    @Test
    void thatAWrongSpecificationVariableIsOneDiagnosticWithoutAnAddress() {
        List<Diagnostic> diagnostics = refused(Specification.start("BROKEN", "a broken variable", "start")
                .configure(context().topic("broken").variable("first", "${cast.toLong(pageSize) +}"))
                .function(get("start").url(START_URL)));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        assertNull(diagnostics.getFirst().address());
        assertEquals("variables[first]", diagnostics.getFirst().field());
        assertEquals(new Diagnostic.Range(24, 25), diagnostics.getFirst().range());
        assertTrue(diagnostics.getFirst().toString().contains("(specification) (variables[first])"),
                diagnostics.getFirst()::toString);
    }

    // a header of the specification is a template and has no step; the same wrong header of a step is its own
    // diagnostic, at the step's address
    @Test
    void thatAWrongSpecificationHeaderIsOneDiagnosticWithoutAnAddress() {
        String wrong = "Bearer ${token +}";
        List<Diagnostic> diagnostics = refused(Specification.start("BROKEN", "a broken header", "start")
                .configure(context().topic("broken").header("Authorization", wrong))
                .function(get("start").url(START_URL).header("Authorization", wrong)));

        assertEquals(2, diagnostics.size(), diagnostics::toString);
        assertEquals("start", diagnostics.getFirst().address().toString());
        String field = "headers[Authorization]";
        assertEquals(field, diagnostics.getFirst().field());
        assertNull(diagnostics.get(1).address());
        assertEquals(field, diagnostics.get(1).field());
        assertEquals(new Diagnostic.Range(15, 16), diagnostics.get(1).range());
        assertEquals("ERROR expression.syntax (specification) (" + field + ") [15-16]: The expression ${token +}"
                        + " does not parse: parsing error in '+', at line 1, column 7 of the expression",
                diagnostics.get(1).toString());
    }

    @Test
    void thatAWrongEvalIsOneDiagnosticAtItsQuery() {
        List<Diagnostic> diagnostics = refused(start().function(get("start")
                .url(START_URL)
                .pipe(nextPage().output("next", eval("${a +}")))));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        assertEquals("start#0:outputs[next]", diagnostics.getFirst().address().toString());
        assertEquals("expression", diagnostics.getFirst().field());
        assertEquals(new Diagnostic.Range(4, 5), diagnostics.getFirst().range());
    }

    // the condition's text is compiled as an expression and, for the paginate's log line, as a template: one problem
    @Test
    void thatAWrongConditionIsOneDiagnostic() {
        List<Diagnostic> diagnostics = refused(Specification.start("BROKEN", "a broken condition", "loop")
                .configure(context().topic("broken"))
                .function(paginate("loop")
                        .iterate(execute("page"))
                        .until(whenExpressionIsTrue("${nextPage >}")))
                .function(get("page").url(START_URL)));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        assertEquals("loop:condition", diagnostics.getFirst().address().toString());
        assertEquals("expression", diagnostics.getFirst().field());
    }

    // the function is reached from two places, so its URL is at two addresses: reported once, at the first
    @Test
    void thatAWrongTextInAFunctionCalledFromTwoPlacesIsOneDiagnostic() {
        List<Diagnostic> diagnostics = refused(start()
                .function(get("start").url(START_URL).pipe(execute("items")).pipe(execute("items")))
                .function(get("items").url("${a +}")));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        assertEquals("start#0/items", diagnostics.getFirst().address().toString());
        assertEquals("url", diagnostics.getFirst().field());
    }

    @Test
    void thatTwoWrongTextsAreTwoDiagnosticsInThePlansOrder() {
        List<Diagnostic> diagnostics = refused(start()
                .function(get("start").url("${a +}").pipe(execute("next")))
                .function(get("next").url("${b")));

        assertEquals(List.of("expression.syntax start (url)", "expression.unterminated start#0/next (url)"),
                diagnostics.stream().map(d -> d.code() + " " + d.address() + " (" + d.field() + ")").toList());
    }
}
