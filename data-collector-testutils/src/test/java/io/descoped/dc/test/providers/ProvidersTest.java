package io.descoped.dc.test.providers;

import io.descoped.dc.api.Builders;
import io.descoped.dc.api.ProcessorProvider;
import io.descoped.dc.api.node.Process;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Processors are reached by the names their providers register, never by a class name. Expression functions are
 * tested with their engine, in the enhetsregisteret sample (ExpressionFunctionsTest).
 */
class ProvidersTest {

    @Test
    void thatAProcessNamesItsProvider() {
        Process node = Builders.process("test-next-page").output("next").build();
        assertEquals("test-next-page", node.processor());
        assertEquals(TestProviders.NextPageProcessor.class, ProcessorProvider.find(node.processor()).orElseThrow());
    }

    // the node of a class names the class's provider, so the run finds it without a registration on the worker
    @Test
    void thatAJavaClassBuildsToItsProvidersName() {
        Process node = Builders.process(TestProviders.NextPageProcessor.class).build();
        assertEquals("test-next-page", node.processor());
    }

    // the node of a class no provider registers names the class, which a run finds only when it is registered on the
    // worker
    @Test
    void thatAJavaClassWithoutAProviderBuildsToItsQualifiedName() {
        Process node = Builders.process(UnregisteredProcessor.class).build();
        assertEquals(UnregisteredProcessor.class.getName(), node.processor());
    }

    // a specification is read and built without its providers; the worker refuses a name nobody provides
    @Test
    void thatAnUnknownProviderIsNotFound() {
        Process node = Builders.process("no-such-provider").build();
        assertEquals("no-such-provider", node.processor());
        assertTrue(ProcessorProvider.find(node.processor()).isEmpty());
    }

    static class UnregisteredProcessor extends TestProviders.NextPageProcessor {
    }
}
