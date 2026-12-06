package io.descoped.dc.test.server;

import io.descoped.dc.test.client.TestClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.platform.commons.support.HierarchyTraversalMode;
import org.junit.platform.commons.support.ReflectionSupport;

import javax.inject.Inject;
import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The purpose of this test class is to test TestServerExtension and to assert correct behaviour of its
 * setFieldValueIfInjectionPoint() method.
 */
class TestServerExtensionRegisterTest {

    @RegisterExtension
    static TestServerExtension extension = new TestServerExtension();

    /*
     * Resolve injection points in TestServerExtensionTest
     * Try to inject a VALID TestClient to field testClient
     */

    @Test
    void thatInjectFieldIsValid() throws Exception {
        List<Field> injectFields = ReflectionSupport.findFields(TestServerExtensionTest.class, field -> field.isAnnotationPresent(Inject.class), HierarchyTraversalMode.TOP_DOWN);
        assertFalse(injectFields.isEmpty());
        TestServerExtensionTest test = new TestServerExtensionTest();
        assertNull(injectFields.get(0).get(test));
        assertTrue(extension.setFieldValueIfInjectionPoint(injectFields.get(0), test, TestClient.create(null)));
        assertNotNull(injectFields.get(0).get(test));
    }


    /*
     * Negative test where wrong type is used for injection target.
     * The injection point is found in TestServerExtensionTest and is tried to be injected on this extension
     */

    @Test
    @DisplayName("Try to inject TestClient on TestServerExtension that doesn't declare a valid injection point")
    void thatInjectFieldIsInvalid() {
        List<Field> injectFields = ReflectionSupport.findFields(TestServerExtensionTest.class, field -> field.isAnnotationPresent(Inject.class), HierarchyTraversalMode.TOP_DOWN);
        assertFalse(injectFields.isEmpty());
        Field field = injectFields.get(0);
        TestClient client = TestClient.create(null);
        assertThrows(IllegalArgumentException.class, () -> extension.setFieldValueIfInjectionPoint(field, extension, client));
    }

    @Test
    void thatInjectFieldIsNotAllowedOnFinalField() {
        List<Field> injectFields = ReflectionSupport.findFields(Immutable.class, field -> field.isAnnotationPresent(Inject.class), HierarchyTraversalMode.TOP_DOWN);
        assertFalse(injectFields.isEmpty());
        Immutable immutable = new Immutable();
        Field field = injectFields.get(0);
        assertThrows(TestServerException.class, () -> extension.setFieldValueIfInjectionPoint(field, immutable, "test"));
    }

    static class Immutable {
        @Inject
        final String text;

        public Immutable() {
            text = null;
        }
    }
}
