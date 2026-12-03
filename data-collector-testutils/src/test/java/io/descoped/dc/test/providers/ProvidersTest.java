package io.descoped.dc.test.providers;

import io.descoped.dc.api.Builders;
import io.descoped.dc.api.ProcessorProvider;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.el.ExpressionLanguage;
import io.descoped.dc.api.node.Process;
import io.descoped.dc.api.node.builder.ProcessBuilder;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.api.Specification;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Processors and expression functions are reached by the names their providers register, never by a class name.
 */
class ProvidersTest {

    @Test
    void thatAProcessNamesItsProvider() {
        String json = Builders.process("test-next-page").output("next").serialize();
        assertTrue(json.contains("\"processor\" : \"test-next-page\""), json);

        ProcessBuilder deserialized = Specification.deserialize(json, ProcessBuilder.class);
        Process node = deserialized.build();
        assertEquals("test-next-page", node.processor());
        assertEquals(TestProviders.NextPageProcessor.class, ProcessorProvider.find(node.processor()).orElseThrow());
        assertEquals(json, deserialized.serialize());
    }

    @Test
    void thatAJavaClassIsWrittenAsItsProvidersName() {
        String json = Builders.process(TestProviders.NextPageProcessor.class).output("next").serialize();
        assertTrue(json.contains("\"processor\" : \"test-next-page\""), json);
        assertEquals(TestProviders.NextPageProcessor.class, ProcessorProvider.find("test-next-page").orElseThrow());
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

    @Test
    void thatAClassNameInASpecificationIsNotRead() {
        String json = """
                {
                  "type" : "Process",
                  "processorClass" : "io.descoped.dc.test.providers.TestProviders$NextPageProcessor",
                  "requiredOutputs" : [ "next" ]
                }
                """;
        assertThrows(RuntimeException.class, () -> Specification.deserialize(json, ProcessBuilder.class));
    }

    // a specification is read and built without its providers; the worker refuses a name nobody provides
    @Test
    void thatAnUnknownProviderIsNotFound() {
        Process node = Builders.process("no-such-provider").build();
        assertEquals("no-such-provider", node.processor());
        assertTrue(ProcessorProvider.find(node.processor()).isEmpty());
    }

    @Test
    void thatExpressionsCallRegisteredFunctionsOnly() {
        ExpressionLanguage el = new ExpressionLanguage(ExecutionContext.empty());
        assertEquals("signed:x", el.evaluateExpression("${sign.hmac('x')}"));
        try {
            assertNull(el.evaluateExpression("${sign.getClass().getClassLoader()}"));
        } catch (RuntimeException _) {
            // refused
        }
    }

    @Test
    void thatAJavaSpecificationWithUnregisteredClassesIsNotWritten() {
        SpecificationBuilder specification = Specification.start("id", "name", "start")
                .function(Builders.get("start").url("http://localhost/").pipe(Builders.process(UnregisteredProcessor.class)));
        assertThrows(RuntimeException.class, specification::serialize);
    }

    static class UnregisteredProcessor extends TestProviders.NextPageProcessor {
    }
}
