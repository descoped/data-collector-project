package io.descoped.dc.test.providers;

import io.descoped.dc.api.Processor;
import io.descoped.dc.api.ProcessorProvider;
import io.descoped.dc.api.context.ExecutionContext;

import java.util.Map;

/**
 * Providers registered in this module's test resources, as a deployment registers its own.
 */
public final class TestProviders {

    private TestProviders() {
    }

    /**
     * A processor that sets {@code next} to {@code 42}.
     */
    public static class NextPageProcessor implements Processor {
        @Override
        public ExecutionContext process(ExecutionContext input) {
            return ExecutionContext.empty().variable("next", "42");
        }

        @Override
        public Map<String, Object> process(Input input) {
            return Map.of("next", "42");
        }
    }

    /**
     * Registers {@link NextPageProcessor} as {@code test-next-page}.
     */
    public static class NextPageProcessorProvider implements ProcessorProvider {
        @Override
        public String name() {
            return "test-next-page";
        }

        @Override
        public Class<? extends Processor> processorClass() {
            return NextPageProcessor.class;
        }
    }
}
