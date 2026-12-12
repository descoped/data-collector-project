package io.descoped.dc.samples;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;

/**
 * The specifications the samples run, each a text of the test's own, read into its model as the server reads the body
 * of {@code PUT /tasks}; a text with a diagnostic fails the test.
 */
public final class ExampleSpecifications {

    private ExampleSpecifications() {
    }

    /**
     * The model of a text.
     *
     * @param file the name of the text, for its diagnostics
     * @param text the text of a specification
     * @return the model
     */
    public static Specification read(String file, String text) {
        ReadResult read = SpecificationReader.read(file, text);
        if (read.hasErrors()) {
            throw new IllegalStateException(file + " has diagnostics: " + read.diagnostics());
        }
        return read.specification();
    }
}
