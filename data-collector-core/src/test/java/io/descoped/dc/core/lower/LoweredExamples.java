package io.descoped.dc.core.lower;

import io.descoped.dc.api.Specification;
import io.descoped.dc.core.SpecificationSource;

import java.nio.file.Path;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * The example specifications lowered to today's nodes, for the tests of the lowering and of today's engine.
 */
public final class LoweredExamples {

    private LoweredExamples() {
    }

    /**
     * A document read into the model and lowered; the test fails when the reading, the checks on the model or the
     * lowering give a diagnostic, an error or a warning.
     *
     * @param document the document
     * @return the specification
     */
    public static Specification lowered(Path document) {
        LoweredSpecification lowered = Lowering.lower(SpecificationSource.model(document));
        if (!lowered.diagnostics().isEmpty()) {
            fail("the lowering has diagnostics:\n" + lowered.diagnostics().stream().map(String::valueOf)
                    .collect(Collectors.joining("\n")));
        }
        return lowered.specification();
    }
}
