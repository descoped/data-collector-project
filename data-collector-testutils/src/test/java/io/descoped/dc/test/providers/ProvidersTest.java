package io.descoped.dc.test.providers;

import io.descoped.dc.api.ProcessorProvider;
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
        assertEquals(TestProviders.NextPageProcessor.class, ProcessorProvider.find("test-next-page").orElseThrow());
    }

    // a specification is read and built without its providers; the worker refuses a name nobody provides
    @Test
    void thatAnUnknownProviderIsNotFound() {
        assertTrue(ProcessorProvider.find("no-such-provider").isEmpty());
    }
}
