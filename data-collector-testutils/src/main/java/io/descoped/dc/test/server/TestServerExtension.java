package io.descoped.dc.test.server;

import io.descoped.dc.test.client.TestClient;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ParameterContext;
import org.junit.jupiter.api.extension.ParameterResolver;
import org.junit.platform.commons.support.HierarchyTraversalMode;
import org.junit.platform.commons.support.ReflectionSupport;

import javax.inject.Inject;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Starts the test server every test class that extends with it shares in a JVM ({@link TestServerFactory}), at the
 * first of them, and stops it when the JVM's tests are done; it gives each test the server and its client, in the
 * fields marked {@code @Inject} and in parameters of their types.
 * <p>
 * Part of the harness of dc's own tests, not of the test kit: it may change in any version.
 */
public class TestServerExtension implements BeforeAllCallback, BeforeEachCallback, ParameterResolver {

    // where the server is kept: the root of the test plan, so every class shares it and JUnit closes it at the end
    private static final ExtensionContext.Namespace NAMESPACE =
            ExtensionContext.Namespace.create(TestServerExtension.class);

    private final TestServerFactory testServerFactory;

    /**
     * Creates the extension; JUnit calls it.
     */
    public TestServerExtension() {
        testServerFactory = TestServerFactory.instance();
    }

    boolean setFieldValueIfInjectionPoint(Field field, Object instance, Object value) {
        if (field.isAnnotationPresent(Inject.class) && value.getClass().isAssignableFrom(field.getType())) {
            try {
                if (Modifier.isFinal(field.getModifiers())) {
                    throw new IllegalAccessException("Illegal access to final field: " + instance.getClass().getName() + "." + field.getName());
                }
                field.setAccessible(true);
                field.set(instance, value);
                return true;
            } catch (IllegalArgumentException e) {
                throw e;
            } catch (IllegalAccessException e) {
                throw new TestServerException(e);
            }
        }
        return false;
    }

    // the started server of the test plan
    private TestServerResource startedServer(ExtensionContext context) {
        TestServerResource resource = context.getRoot().getStore(NAMESPACE).computeIfAbsent(TestServerResource.class,
                _ -> new TestServerResource(testServerFactory.newServer()), TestServerResource.class);
        resource.startIfInactive();
        testServerFactory.setCurrentTestServerResource(resource);
        return resource;
    }

    @Override
    public void beforeAll(ExtensionContext context) {
        startedServer(context);
    }

    @Override
    public void beforeEach(ExtensionContext context) {
        TestServerResource resource = startedServer(context);
        Object testInstance = context.getRequiredTestInstance();
        List<Field> injectFields = ReflectionSupport.findFields(context.getRequiredTestClass(),
                field -> field.isAnnotationPresent(Inject.class), HierarchyTraversalMode.TOP_DOWN);
        for (Field field : injectFields) {
            setFieldValueIfInjectionPoint(field, testInstance, resource.getServer());
            setFieldValueIfInjectionPoint(field, testInstance, resource.getClient());
        }
    }

    @Override
    public boolean supportsParameter(ParameterContext parameterContext, ExtensionContext extensionContext) {
        Class<?> type = parameterContext.getParameter().getType();
        return type.equals(TestServer.class) || type.equals(TestClient.class);
    }

    @Override
    public Object resolveParameter(ParameterContext parameterContext, ExtensionContext extensionContext) {
        TestServerResource resource = startedServer(extensionContext);
        return parameterContext.getParameter().getType().equals(TestServer.class) ? resource.getServer()
                : resource.getClient();
    }

    // JUnit closes an AutoCloseable value when its store is closed
    class TestServerResource implements AutoCloseable {

        private final TestServer testServer;
        private final TestClient testClient;
        private final Object lock = new Object();
        private final AtomicBoolean started = new AtomicBoolean(false);

        public TestServerResource(TestServer testServer) {
            this.testServer = testServer;
            this.testClient = TestClient.create(testServer);
        }

        public TestServer getServer() {
            return testServer;
        }

        public TestClient getClient() {
            return testClient;
        }

        public void startIfInactive() {
            synchronized (lock) {
                if (started.get()) {
                    return;
                }
                testServer.start();
                started.set(true);
            }
        }

        public void stop() {
            synchronized (lock) {
                if (!started.get()) {
                    return;
                }
                testServer.stop();
                started.set(false);
            }
        }

        @Override
        public void close() {
            stop();
        }
    }
}
