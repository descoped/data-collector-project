package io.descoped.dc.integration.query;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.SpecificationCase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Adding a query language is one class and one service line: {@link RowsLanguage} is registered in this module's
 * test resources, on the class path, as a deployment registers its own, and a text uses it by its name. Its items are
 * split, keyed by a pipeline that gives one of its values to a regular expression, and stored as the language writes
 * them. The test is here and not in data-collector-core: core's tests are patched into its named module, where the
 * service loader does not read {@code META-INF/services}. Its run is a case of the test kit
 * ({@link SpecificationCase}), as a plug-in's own tests would write it.
 */
class QueryLanguageProviderTest {

    static final String ORIGIN = "https://api.example.test";
    static final String BODY = "books 2\nbook 1 Dune\nbook 2 Emma\n";

    static final String SPECIFICATION = """
            specification ROWS "rows" {
              uses api 1, regex 1, rows 1
              topic "rows"

              get list "https://api.example.test/list" {
                items rows 'book ' key rows 'book ' | regex '^[0-9]+' {
                  store item
                }
              }
            }
            """;

    @Test
    void thatTheCheckFindsTheLanguageByItsName() {
        SpecificationCheck check = SpecificationCheck.of(SpecificationCase.read(SPECIFICATION));
        assertEquals(List.of(), check.diagnostics());

        List<Diagnostic> unknown = SpecificationCheck.of(SpecificationCase.read(
                SPECIFICATION.replace("key rows", "key words").replace("rows 1", "rows 1, words 1"))).diagnostics();
        assertEquals(1, unknown.size(), unknown::toString);
        assertEquals("spec.unknown-feature", unknown.getFirst().code());
        assertEquals("The feature words is not one dc has: it has api 1, crawl 1, journey 1, auth 1, css 1, jq 1, regex 1,"
                + " rows 1.2, xpath 1, sign 1, hmac 1, jws 1, typed 1, browser 1, files 1, scripted 1, catalog 1, probe 1,"
                + " sharepoint 1",
                unknown.getFirst().message());
    }

    // a name on the uses line of the other kind is not one the text may use as this kind: the check says what it is
    @Test
    void thatAFeatureOfTheOtherKindIsSaidToBeWhatItIs() {
        List<Diagnostic> query = SpecificationCheck.of(SpecificationCase.read(
                SPECIFICATION.replace("key rows", "key sign").replace("rows 1", "rows 1, sign 1"))).diagnostics();
        assertEquals(1, query.size(), query::toString);
        assertEquals("spec.not-in-uses", query.getFirst().code());
        assertEquals("A query in sign: sign is a provider of functions, not a query language",
                query.getFirst().message());

        List<Diagnostic> call = SpecificationCheck.of(SpecificationCase.read(
                SPECIFICATION.replace("/list\"", "/list?s=${rows.f()}\""))).diagnostics();
        assertEquals(1, call.size(), call::toString);
        assertEquals("spec.not-in-uses", call.getFirst().code());
        assertEquals("The call rows.f: rows is a query language, not a provider of functions",
                call.getFirst().message());
    }

    @Test
    @Timeout(60)
    void thatARunSplitsKeysAndStoresByTheLanguage() throws InterruptedException {
        try (SpecificationCase rows = SpecificationCase.open().scripted(ORIGIN)) {
            rows.source().script(request -> Answer.text(200, BODY));

            rows.run(SPECIFICATION).assertCompleted();

            assertEquals(List.of("1", "2"), rows.positions("rows"));
            assertEquals(List.of("book 1 Dune", "book 2 Emma"),
                    rows.messages("rows").stream().map(message -> message.text("item")).toList());
            assertEquals(List.of("GET /list"), rows.source().lines());
        }
    }
}
