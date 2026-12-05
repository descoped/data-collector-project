package io.descoped.dc.api;

import io.descoped.dc.api.http.Response;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Custom code that a {@code process} step runs; see {@link ProcessorProvider}.
 */
public interface Processor {

    /**
     * Runs on the input.
     *
     * @param input the response of the function the step is in, and the variables the step sees
     * @return the variables the processor sets, which the later steps of the function see; never {@code null}
     */
    Map<String, Object> process(Input input);

    /**
     * What a processor is given.
     *
     * @param response  the response of the function the {@code process} step is in
     * @param variables the variables the step sees, which the processor cannot change
     */
    record Input(Response response, Map<String, Object> variables) {

        /**
         * Creates the input, with an unmodifiable copy of the variables, in their order; a variable may be
         * {@code null}.
         *
         * @param response  the response
         * @param variables the variables
         * @throws NullPointerException if a part is {@code null}
         */
        public Input {
            Objects.requireNonNull(response, "response");
            variables = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(variables, "variables")));
        }
    }
}
