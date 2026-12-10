package io.descoped.dc.core;

import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.inject.Inject;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of what a value gives in a run: a whole number and a boolean as a query, a name, and a query, each a call
 * argument put into a text body, so the source sees its value exactly; a name nobody sets and a call of a function no
 * provider gives, which refuse the worker. The arguments of the call of a feed (section 5, C21, H2c) are pinned in
 * PaginationPinsTest.
 */
@ExtendWith(TestServerExtension.class)
class ValueRunPinsTest {

    static final String SPECIFICATION = """
            specification values "values" {
              uses api 1, jq 1, xpath 1, regex 1
              topic "values"

              get list "https://source.test/items" {
                items jq '.items[]' key jq '.id' {
                  call send(v = %s)
                  store item
                }
              }

              post send(v) "https://source.test/send" {
                body text "[${v}]"
              }
            }
            """;

    @Inject
    TestServer testServer;

    EngineCase engineCase() {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.source().script(request -> Answer.json("/items".equals(request.path())
                ? """
                {"items": [{"id": "1", "n": 2.50}]}""" : "{}"));
        return engineCase;
    }

    // a value keeps its type and is written into the text as its text: a whole number and a boolean as written, the
    // key of the item as its text, and a decimal of a query without trailing zeros
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            7          | 7
            -7         | -7
            true       | true
            key        | 1
            jq '.n'    | 2.5
            """)
    @Timeout(60)
    void thatAValueGivesItsText(String value, String text) throws Exception {
        try (EngineCase engineCase = engineCase()) {
            Ending ending = engineCase.run(SPECIFICATION.formatted(value));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals("[" + text + "]", engineCase.source().requests().get(1).bodyText());
        }
    }

    // N5a: a name nobody sets refuses the worker, at the place that reads it. Nothing is asked
    @Test
    @Timeout(60)
    void thatANameNobodySetsRefusesTheWorker() {
        try (EngineCase engineCase = engineCase()) {
            String text = SPECIFICATION.formatted("nobody");
            PlanException refused = assertThrows(PlanException.class, () -> engineCase.start(text));

            assertTrue(refused.getMessage().contains("variable.unset list#0.0:arguments[v]"), refused::getMessage);
            assertTrue(refused.getMessage().contains("The value nobody is read by the argument v of the call of"
                    + " send"), refused::getMessage);
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    // a call of a provider dc does not have refuses the worker, at the uses line that names it; the message names the
    // features dc has, and nothing is asked
    @Test
    @Timeout(60)
    void thatACallOfAFunctionNoProviderGivesRefusesTheWorker() {
        try (EngineCase engineCase = engineCase()) {
            String text = SPECIFICATION.formatted("key").replace("body text \"[${v}]\"",
                    "body text \"[${sign.hmac(v)}]\"").replace("regex 1", "regex 1, sign 1");
            PlanException refused = assertThrows(PlanException.class, () -> engineCase.start(text));

            assertTrue(refused.getMessage().contains("spec.unknown-feature"), refused::getMessage);
            assertTrue(refused.getMessage().contains("The feature sign is not one dc has: it has api 1, crawl 1, journey 1, auth 1,"
                    + " css 1, jq 1, regex 1, xpath 1"), refused::getMessage);
            assertEquals(List.of(), engineCase.source().lines());
        }
    }
}
