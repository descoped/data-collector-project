package io.descoped.dc.test.providers;

import io.descoped.dc.api.Builders;
import io.descoped.dc.api.node.Process;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The process node of today's engine names the processor it runs: the name it is given, or the name a provider
 * registers for a class.
 */
class ProcessNodeTest {

    static final String NEXT_PAGE = "test-next-page";

    @Test
    void thatAProcessNodeKeepsTheNameItIsGiven() {
        Process named = Builders.process(NEXT_PAGE).output("next").build();
        Process unknown = Builders.process("no-such-provider").build();
        assertEquals(NEXT_PAGE, named.processor());
        assertEquals("no-such-provider", unknown.processor());
    }

    // the node of a class names the class's provider, so the run finds it without a registration on the worker
    @Test
    void thatAJavaClassBuildsToItsProvidersName() {
        Process node = Builders.process(TestProviders.NextPageProcessor.class).build();
        assertEquals(NEXT_PAGE, node.processor());
    }

    // the node of a class no provider registers names the class, which a run finds only when it is registered on the
    // worker
    @Test
    void thatAJavaClassWithoutAProviderBuildsToItsQualifiedName() {
        Process node = Builders.process(UnregisteredProcessor.class).build();
        assertEquals(UnregisteredProcessor.class.getName(), node.processor());
    }

    static class UnregisteredProcessor extends TestProviders.NextPageProcessor {
    }
}
