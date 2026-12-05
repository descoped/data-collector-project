package io.descoped.dc.core.executor;

import io.descoped.dc.api.ModelDump;
import io.descoped.dc.core.SpecificationSource;
import io.descoped.dc.core.lower.LoweredExamples;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * What the check of a model makes for today's engine: the lowered nodes and the plan, which the engine that runs the
 * model ({@code -Ddc.engine=model}) does not make, and the check of nodes. The rest of the check is
 * SpecificationCheckTest's.
 */
class SpecificationCheckOldEngineTest {

    @TestFactory
    Stream<DynamicTest> everyExampleIsLoweredAsTheLoweringLowersIt() {
        return SpecificationSource.documents().stream().map(document -> DynamicTest.dynamicTest(
                document.getFileName().toString(), () -> {
                    SpecificationCheck check = SpecificationCheck.of(SpecificationSource.model(document));
                    if (EngineSwitch.runsTheModel()) {
                        assertNull(check.specification(), "nothing is lowered");
                    } else {
                        assertEquals(ModelDump.dump(LoweredExamples.lowered(document)),
                                ModelDump.dump(check.specification()));
                    }
                }));
    }

    // a text of a step: a plan is made on today's engine only
    @Test
    void aPlanIsMadeOnTodaysEngineOnly() {
        SpecificationCheck check = SpecificationCheck.of(SpecificationCheckTest.model(SpecificationCheckTest.NESTED));

        if (EngineSwitch.runsTheModel()) {
            assertNull(check.plan(), "no plan is made");
        } else {
            assertNotNull(check.plan());
        }
    }

    // an error of the model stops the check before the lowering
    @Test
    void anErrorOfTheModelLowersNothing() {
        SpecificationCheck check = SpecificationCheck.of(SpecificationCheckTest.model(SpecificationCheckTest.CALL_OF_NOTHING));

        assertNull(check.specification());
        assertNull(check.plan());
    }

    @Test
    void aCheckOfNodesHasNoDiagnosticOfAModel() {
        SpecificationCheck check = SpecificationCheck.of(LoweredExamples.lowered(SpecificationSource.PAGE_TEST));

        assertFalse(check.hasErrors());
        assertEquals(List.of(), check.modelDiagnostics());
        assertEquals(check.diagnostics(), check.compileDiagnostics());
    }

    @Test
    void theBuilderOfAWorkerOfAModelHoldsTheModelAndNoNodes() {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(SpecificationSource.model(SpecificationSource.PAGE_TEST));
        builder.build();

        assertNull(builder.getSpecification(), "the builder holds the model, not nodes");
    }
}
