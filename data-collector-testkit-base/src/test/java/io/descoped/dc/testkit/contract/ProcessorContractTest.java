package io.descoped.dc.testkit.contract;

import io.descoped.dc.api.Processor;
import io.descoped.dc.api.ProcessorProvider;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/*
 * The contract of a processor, held by a small one: it counts the lines of the body and gives the count as a variable.
 */
class ProcessorContractTest extends ProcessorContract {

    /**
     * Counts the lines of the answer's body.
     */
    public static class LineCount implements Processor {

        /**
         * Made by dc for each step.
         */
        public LineCount() {
            // no state
        }

        @Override
        public Map<String, Object> process(Input input) {
            String body = new String(input.body(), StandardCharsets.UTF_8);
            return Map.of("lines", body.isEmpty() ? 0 : body.split("\n", -1).length);
        }
    }

    @Override
    protected ProcessorProvider provider() {
        return new ProcessorProvider() {
            @Override
            public String name() {
                return "line-count";
            }

            @Override
            public Class<? extends Processor> processorClass() {
                return LineCount.class;
            }
        };
    }

    @Override
    protected Processor.Input input(String secret) {
        return new Processor.Input("https://source.test/list?key=" + secret, 200,
                Map.of("Authorization", List.of("Bearer " + secret)),
                ("first\n" + secret + "\nlast").getBytes(StandardCharsets.UTF_8), Map.of("token", secret));
    }
}
