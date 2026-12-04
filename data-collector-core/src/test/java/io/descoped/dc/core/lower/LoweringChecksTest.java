package io.descoped.dc.core.lower;

import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.model.Method;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Store;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.ModelCheckCodes;
import io.descoped.dc.api.plan.ModelChecks;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.api.plan.StepAddress;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static io.descoped.dc.core.lower.LoweringDiagnosticsTest.PAGE;
import static io.descoped.dc.core.lower.LoweringDiagnosticsTest.get;
import static io.descoped.dc.core.lower.LoweringDiagnosticsTest.items;
import static io.descoped.dc.core.lower.LoweringDiagnosticsTest.specification;
import static io.descoped.dc.core.lower.LoweringDiagnosticsTest.store;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The lowering runs the checks on the model first: their errors are its result and nothing is lowered; their warnings
 * do not stop it and come with the lowered specification.
 */
class LoweringChecksTest {

    private static final String UNUSED = "unused";

    @Test
    void theErrorsOfTheChecksAreTheResultAndNothingIsLowered() {
        // a store outside items is the checks' error; the query language the nodes do not have is never looked at
        Store store = new Store(new Template("entry"), Map.of());
        LanguageQuery unknown = new LanguageQuery("jsonpath", "$.items", null, Map.of());
        Specification model = specification(get(store, items(unknown, store)));
        LoweredSpecification lowered = Lowering.lower(model);
        assertTrue(lowered.hasErrors());
        assertNull(lowered.specification());
        assertEquals(ModelChecks.check(model), lowered.diagnostics());
        assertEquals(List.of(ModelCheckCodes.STORE_OUTSIDE_ITEMS),
                lowered.diagnostics().stream().map(Diagnostic::code).toList());
        assertEquals(StepAddress.of(PAGE).step("steps", 0), lowered.diagnostics().getFirst().address());
        assertThrows(PlanException.class, lowered::orElseThrow);
    }

    @Test
    void aWarningOfTheChecksDoesNotStopTheLowering() {
        Request unused = LoweringDiagnosticsTest.request(UNUSED, Method.GET, null, null, List.of());
        LoweredSpecification lowered = Lowering.lower(specification(get(items(store())), unused));
        assertNotNull(lowered.orElseThrow());
        assertEquals(List.of(ModelCheckCodes.UNREACHABLE_FUNCTION),
                lowered.diagnostics().stream().map(Diagnostic::code).toList());
        assertEquals(Diagnostic.Severity.WARNING, lowered.diagnostics().getFirst().severity());
        assertEquals(2, lowered.orElseThrow().functions().size());
    }

    @Test
    void theWarningsComeFirstWhenTheLoweringFails() {
        LanguageQuery unknown = new LanguageQuery("jsonpath", "$.items", null, Map.of());
        Request unused = LoweringDiagnosticsTest.request(UNUSED, Method.GET, null, null, List.of());
        LoweredSpecification lowered = Lowering.lower(specification(get(items(unknown, store())), unused));
        assertTrue(lowered.hasErrors());
        assertEquals(List.of(ModelCheckCodes.UNREACHABLE_FUNCTION, LoweringCodes.UNKNOWN_LANGUAGE),
                lowered.diagnostics().stream().map(Diagnostic::code).toList());
    }
}
