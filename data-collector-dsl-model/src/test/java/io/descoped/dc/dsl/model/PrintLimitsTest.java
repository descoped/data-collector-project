package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Call;
import io.descoped.dc.api.model.Eval;
import io.descoped.dc.api.model.Expression;
import io.descoped.dc.api.model.Items;
import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Step;
import io.descoped.dc.api.model.Store;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.dsl.SpecificationParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The printer's limits: a model of 20,000 steps and one with a query of 5,000 terms print, which a printer that is
 * linear in the size of the model does at once; items and each blocks nested 64 deep print and read back, and 65 deep
 * are the diagnostic, since the parser reads no deeper.
 */
class PrintLimitsTest {

    private static final int STEPS = 20_000;
    private static final int TERMS = 5_000;
    private static final String F = "f";

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aModelOfTwentyThousandStepsPrints() {
        List<Step> steps = new ArrayList<>(STEPS);
        for (int i = 0; i < STEPS; i++) {
            steps.add(i % 2 == 0 ? new Store(new Template("entry-${position}"), Map.of())
                    : new Call("g", Map.of("id", Models.jq(".id")), List.of()));
        }
        Specification model = Models.specification(Models.get(F, steps.toArray(Step[]::new)));
        String text = Printed.text(model, "steps");
        Printed.assertReadsBack(model, text, "steps");
        assertEquals(STEPS, ((Request) SpecificationReader.read(Printed.FILE, text).specification().functions()
                .get(F)).steps().size());
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aQueryOfFiveThousandTermsPrints() {
        Query query = Models.jq(".");
        for (int i = 1; i < TERMS; i++) {
            query = i % 2 == 0 ? new LanguageQuery("jq", ".", query, Map.of())
                    : new Eval(query, "v", new Expression("v"));
        }
        String text = Printed.text(Models.specification(Models.get(F, new Items(query, Models.jq("."), Map.of(),
                List.of()))), "terms");
        assertEquals(TERMS - 1, text.chars().filter(c -> c == '|').count());
        assertFalse(SpecificationReader.read(Printed.FILE, text).hasErrors());
    }

    @Test
    void blocksNestedSixtyFourDeepPrintAndReadBack() {
        Specification model = Models.specification(Models.get(F, PrintDiagnosticsTest.nested(
                SpecificationParser.MAX_NESTING)));
        String text = Printed.text(model, "nested");
        Printed.assertReadsBack(model, text, "nested");
        assertEquals(SpecificationParser.MAX_NESTING, text.lines().filter(line -> line.endsWith("{")).count() - 2);
    }

    @Test
    void blocksNestedSixtyFiveDeepAreTheDiagnostic() {
        List<Diagnostic> diagnostics = SpecificationPrinter.print(Models.specification(Models.get(F,
                PrintDiagnosticsTest.nested(SpecificationParser.MAX_NESTING + 1)))).diagnostics();
        assertEquals(1, diagnostics.size());
        assertEquals(PrintCodes.TOO_DEEP, diagnostics.getFirst().code());
        assertEquals("f#0" + ".0".repeat(SpecificationParser.MAX_NESTING), diagnostics.getFirst().address()
                .toString());
    }
}
