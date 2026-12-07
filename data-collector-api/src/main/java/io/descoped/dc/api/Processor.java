package io.descoped.dc.api;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Custom code that a {@code process} step runs; see {@link ProcessorProvider}.
 */
public interface Processor {

    /**
     * Runs on the input.
     *
     * @param input the answer of the function the step is in, and the variables the step sees
     * @return the variables the processor sets, which the later steps of the function see; never {@code null}
     */
    Map<String, Object> process(Input input);

    /**
     * What a processor is given: the answer of the function the {@code process} step is in, as plain values, and the
     * variables the step sees.
     *
     * @param url       the URL the answer came from
     * @param status    the status of the answer, or {@code -1} for a fetch that has none
     * @param headers   the headers of the answer by name, in the order they came; a name given twice has two values
     * @param body      the body of the answer; empty when the body was written to a file, as for an item stream
     * @param variables the variables the step sees, which the processor cannot change
     */
    record Input(String url, int status, Map<String, List<String>> headers, byte[] body,
                 Map<String, Object> variables) {

        /**
         * Creates the input, with unmodifiable copies of the headers and the variables, in their order, and a copy of
         * the body; a variable may be {@code null}.
         *
         * @param url       the URL
         * @param status    the status, or {@code -1}
         * @param headers   the headers
         * @param body      the body
         * @param variables the variables
         * @throws NullPointerException if a part other than the URL is {@code null}
         */
        public Input {
            Map<String, List<String>> copy = new LinkedHashMap<>();
            Objects.requireNonNull(headers, "headers").forEach((name, values) ->
                    copy.put(Objects.requireNonNull(name, "a name of the headers"), List.copyOf(values)));
            headers = Collections.unmodifiableMap(copy);
            body = Objects.requireNonNull(body, "body").clone();
            variables = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(variables, "variables")));
        }

        /**
         * The body of the answer. Each call returns a new copy of the bytes, so the input stays as dc gave it: read the
         * body once and keep it, rather than calling this for each look at it.
         *
         * @return a copy of the bytes
         */
        @Override
        public byte[] body() {
            return body.clone();
        }

        // equal on the content of the body, as on the other components
        @Override
        public boolean equals(Object other) {
            return other instanceof Input(var otherUrl, int otherStatus, var otherHeaders, var otherBody,
                                          var otherVariables)
                    && Objects.equals(url, otherUrl) && status == otherStatus && headers.equals(otherHeaders)
                    && Arrays.equals(body, otherBody) && variables.equals(otherVariables);
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(url, status, headers, variables) + Arrays.hashCode(body);
        }

        /**
         * The status, the names of the headers and of the variables and the size of the body, never the URL or a
         * value: each may hold a secret.
         *
         * @return the text for a log or a message
         */
        @Override
        public String toString() {
            return "Input[status=" + status + ", headers=" + headers.keySet() + ", body=" + body.length
                    + " bytes, variables=" + variables.keySet() + "]";
        }
    }
}
