package io.descoped.dc.core.el;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.TextModels;
import io.descoped.dc.core.compile.CompiledModel;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The table of compiled texts of a run: each text of a specification compiled once, shared by the threads of a run and
 * by the runs of one specification; a text that holds an expression that is not valid refuses the specification, with
 * a diagnostic at the place of the text in the model and its field. The compile is the compile of the model
 * ({@link CompiledModel}); a worker's build refuses what it finds an error in (SpecificationCheckTest).
 */
class CompiledTextsTest {

    static final String URL = "https://api.example.test/items?page=${fromPage}&pageSize=${pageSize}";
    static final String START_URL = "https://api.example.test/start";
    static final String SYNTAX = "expression.syntax";
    static final String HEADER = "source.headers[Authorization]";
    static final String NEXT_PAGE = "${nextPage}";
    static final String FIELD = "url";
    static final String PLACEHOLDER = "PLACEHOLDER";

    // the feed loop is called from two places, and compiled once
    static final String SPECIFICATION = """
            specification TEXTS "compiled texts" {
              topic "texts"
              parameter pageSize = "10"
              parameter first    = ${cast.toLong(pageSize) + 1}

              get start "https://api.example.test/start" {
                call loop(nextPage = jq '.first')
                call loop(nextPage = jq '.second')
              }

              feed loop(nextPage) "https://api.example.test/items?page=${fromPage}&pageSize=${pageSize}" {
                header x-page-size = "${pageSize}"
                start fromPage = ${nextPage}
                items jq '.items[]' key jq '.id' {
                  store entry
                }
                next fromPage = jq '.next'
              }
            }
            """;

    static Specification specification() {
        return TextModels.read(SPECIFICATION);
    }

    static CompiledTexts texts(Specification model) {
        CompiledModel compiled = CompiledModel.compile(model);
        assertEquals(List.of(), compiled.diagnostics());
        return compiled.texts();
    }

    // the diagnostics of the compile of a model, which a worker's build refuses it with
    static List<Diagnostic> refused(Specification model) {
        return CompiledModel.compile(model).diagnostics();
    }

    // a specification of one function, start, that requests the URL and has the lines given
    static String start(String url, String lines) {
        return """
                specification BROKEN "a broken expression" {
                  topic "broken"

                  get start "%s" {
                %s
                  }
                }
                """.formatted(url, lines);
    }

    @Test
    void thatTheTableHoldsEachTextOfASpecificationOnce() {
        CompiledTexts texts = texts(specification());

        assertEquals(Set.of(START_URL, URL, "${pageSize}", "entry", NEXT_PAGE, "texts"), texts.templateTexts(),
                "the URLs, the header, the store's key, the start's value, the topic; a query's text is not a template");
        assertEquals(Set.of(NEXT_PAGE, "10", "${cast.toLong(pageSize) + 1}"), texts.expressionTexts(),
                "the start's value, the specification's parameters");

        assertSame(texts.template(URL), texts.template(URL));
        assertSame(texts.expression(NEXT_PAGE), texts.expression(NEXT_PAGE));
        // a text the table does not hold is compiled each time and not kept
        assertNotSame(texts.template("${pageSize}-x"), texts.template("${pageSize}-x"));
        assertEquals(6, texts.templateTexts().size());
    }

    // a parameter a task gives is a value, never evaluated: its text is not looked at, and the worker is built with a
    // text that would not parse as an expression, with the table of a worker built without it
    @Test
    void thatAParameterATaskGivesIsNeverCompiled() {
        Worker worker = Worker.newBuilder()
                .specification(specification())
                .parameter("first", "pa${ss +}word")
                .build();
        Worker without = Worker.newBuilder().specification(specification()).build();

        CompiledTexts texts = worker.services().get(CompiledTexts.class);
        CompiledTexts expected = without.services().get(CompiledTexts.class);
        assertEquals(expected.templateTexts(), texts.templateTexts());
        assertEquals(expected.expressionTexts(), texts.expressionTexts());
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
                        filled.add(url.text(Scopes.of(Map.of("fromPage", page, "pageSize", pageSize)), FIELD));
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

    // the URL of the start function does not parse: the diagnostic names the request, the field, and the + in the URL
    // that lacks its operand, as JEXL found it at line 1, column 19 of the expression
    @Test
    void thatABrokenExpressionRefusesTheSpecification() {
        String url = "https://api.example.test/${cast.toLong(page) +}";
        List<Diagnostic> diagnostics = refused(TextModels.read(start(url, "")));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        Diagnostic diagnostic = diagnostics.getFirst();
        assertEquals(Diagnostic.Severity.ERROR, diagnostic.severity());
        assertEquals(SYNTAX, diagnostic.code());
        assertEquals("start", diagnostic.address().toString());
        assertEquals(FIELD, diagnostic.field());
        assertEquals(new Diagnostic.Range(45, 46), diagnostic.range());
        assertEquals('+', url.charAt(diagnostic.range().start()));
        assertEquals("The expression ${cast.toLong(page) +} does not parse: parsing error in '+', at line 1, column 19"
                + " of the expression", diagnostic.message());
        assertNull(diagnostic.origin());
    }

    // the text cannot say an expression without its closing brace: the model holds it in the place of a placeholder
    @Test
    void thatAWrongHeaderValueIsOneDiagnosticWithItsHeader() {
        List<Diagnostic> diagnostics = refused(TextModels.read(start(START_URL, """
                    header Accept = "application/json"
                    header x-page-size = "PLACEHOLDER"
                """), PLACEHOLDER, "${pageSize"));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        assertEquals("expression.unterminated", diagnostics.getFirst().code());
        assertEquals("start:headers[x-page-size][0]", diagnostics.getFirst().address().toString());
        assertNull(diagnostics.getFirst().field());
        assertEquals(new Diagnostic.Range(0, 10), diagnostics.getFirst().range());
        assertEquals("The expression that starts at offset 0 is not closed: it has no closing brace", diagnostics.getFirst().message());
    }

    // the text cannot say a name of the state that is an expression: the model holds it in the place of a placeholder
    @Test
    void thatAWrongStateKeyIsOneDiagnosticWithItsKey() {
        List<Diagnostic> diagnostics = refused(TextModels.read(start(START_URL, """
                    items jq '.items[]' key jq '.id' {
                      store entry with { PLACEHOLDER = "value" }
                    }
                """), PLACEHOLDER, "${a +}"));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        assertEquals("start#0.0:state[${a +}]", diagnostics.getFirst().address().toString());
        assertNull(diagnostics.getFirst().field());
        assertEquals(new Diagnostic.Range(4, 5), diagnostics.getFirst().range());
    }

    // a variable of the specification has no step
    @Test
    void thatAWrongSpecificationParameterIsOneDiagnosticWithoutAnAddress() {
        List<Diagnostic> diagnostics = refused(TextModels.read("""
                specification BROKEN "a broken variable" {
                  topic "broken"
                  parameter first = ${cast.toLong(pageSize) +}

                  get start "https://api.example.test/start" {
                  }
                }
                """));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        assertNull(diagnostics.getFirst().address());
        assertEquals("parameters[first]", diagnostics.getFirst().field());
        assertEquals(new Diagnostic.Range(24, 25), diagnostics.getFirst().range());
        assertTrue(diagnostics.getFirst().toString().contains("(specification) (parameters[first])"),
                diagnostics.getFirst()::toString);
    }

    // a header of the source is a template and has no step; the same wrong header of a step is its own
    // diagnostic, at the place of the header's value
    @Test
    void thatAWrongSpecificationHeaderIsOneDiagnosticWithoutAnAddress() {
        List<Diagnostic> diagnostics = refused(TextModels.read("""
                specification BROKEN "a broken header" {
                  topic "broken"
                  source "https://api.example.test" {
                    header Authorization = "Bearer ${token +}"
                  }

                  get start "https://api.example.test/start" {
                    header Authorization = "Bearer ${token +}"
                  }
                }
                """));

        assertEquals(2, diagnostics.size(), diagnostics::toString);
        assertEquals("start:headers[Authorization][0]", diagnostics.getFirst().address().toString());
        assertNull(diagnostics.getFirst().field());
        assertNull(diagnostics.get(1).address());
        assertEquals(HEADER, diagnostics.get(1).field());
        assertEquals(new Diagnostic.Range(15, 16), diagnostics.get(1).range());
        assertEquals("ERROR expression.syntax (specification) (" + HEADER + ") [15-16]: The expression ${token +}"
                        + " does not parse: parsing error in '+', at line 1, column 7 of the expression",
                diagnostics.get(1).toString());
    }

    @Test
    void thatAWrongEvalIsOneDiagnosticAtItsQuery() {
        List<Diagnostic> diagnostics = refused(TextModels.read("""
                specification BROKEN "a broken next" {
                  topic "broken"

                  feed loop "https://api.example.test/start?page=${fromPage}" {
                    start fromPage = 0
                    next fromPage = ${a +}
                  }
                }
                """));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        assertEquals("loop:next:query", diagnostics.getFirst().address().toString());
        assertEquals("expression", diagnostics.getFirst().field());
        assertEquals(new Diagnostic.Range(4, 5), diagnostics.getFirst().range());
    }

    // a value the stop compares is compiled once: one problem, at its side of the stop
    @Test
    void thatAWrongStopIsOneDiagnostic() {
        List<Diagnostic> diagnostics = refused(TextModels.read("""
                specification BROKEN "a broken stop" {
                  topic "broken"

                  feed loop "https://api.example.test/start?page=${fromPage}" {
                    start fromPage = 0
                    next fromPage = jq '.next'
                    stop when ${1 >} = ${true}
                  }
                }
                """));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        assertEquals("loop:stop:left", diagnostics.getFirst().address().toString());
        assertEquals("expression", diagnostics.getFirst().field());
    }

    // the function is called from two places, and compiled once: reported once
    @Test
    void thatAWrongTextInAFunctionCalledFromTwoPlacesIsOneDiagnostic() {
        List<Diagnostic> diagnostics = refused(TextModels.read("""
                specification BROKEN "a broken expression" {
                  topic "broken"

                  get start "https://api.example.test/start" {
                    call items()
                    call items()
                  }

                  get items "${a +}" {
                  }
                }
                """));

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        assertEquals("items", diagnostics.getFirst().address().toString());
        assertEquals(FIELD, diagnostics.getFirst().field());
    }

    // the text cannot say an expression without its closing brace: the model holds it in the place of a placeholder
    @Test
    void thatTwoWrongTextsAreTwoDiagnosticsInTheOrderOfTheCalls() {
        List<Diagnostic> diagnostics = refused(TextModels.read("""
                specification BROKEN "a broken expression" {
                  topic "broken"

                  get start "${a +}" {
                    call next()
                  }

                  get next "PLACEHOLDER" {
                  }
                }
                """, PLACEHOLDER, "${b"));

        assertEquals(List.of("expression.syntax start (url)", "expression.unterminated next (url)"),
                diagnostics.stream().map(d -> d.code() + " " + d.address() + " (" + d.field() + ")").toList());
    }
}
