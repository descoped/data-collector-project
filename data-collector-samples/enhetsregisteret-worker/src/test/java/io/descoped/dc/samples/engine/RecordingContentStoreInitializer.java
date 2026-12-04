package io.descoped.dc.samples.engine;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.content.ContentStream;
import io.descoped.service.provider.api.ProviderConfigurator;
import io.descoped.service.provider.api.ProviderName;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The content store provider {@code recording}: a {@code discarding} store that writes down the calls that open and
 * close (each producer opened through its stream, a discard of a whole topic, each topic closed, a close of the store),
 * so a test can see what a worker does with a store it makes itself. Registered in this module's test resources, on
 * the class path, as a deployment registers its own provider.
 */
@ProviderName("recording")
public class RecordingContentStoreInitializer implements ContentStoreInitializer {

    static final List<String> CALLS = new CopyOnWriteArrayList<>();

    // the calls written down so far, in order
    static List<String> calls() {
        return List.copyOf(CALLS);
    }

    /**
     * Creates the initializer; the service loader calls it.
     */
    public RecordingContentStoreInitializer() {
        // the calls are static: a worker makes its store through the service loader
    }

    @Override
    public Set<String> configurationKeys() {
        return Set.of();
    }

    @Override
    public ContentStore initialize(Map<String, String> configuration) {
        ContentStore store = ProviderConfigurator.configure(ContentStoreInitializer.class, "discarding", configuration);
        CALLS.add("made");
        ContentStream stream = store.contentStream();
        ContentStream recordingStream = proxy(ContentStream.class, (proxy, method, args) -> {
            if ("producer".equals(method.getName())) {
                CALLS.add("producer " + args[0]);
            }
            return invoke(method, stream, args);
        });
        return proxy(ContentStore.class, (proxy, method, args) -> {
            switch (method.getName()) {
                case "contentStream" -> {
                    return recordingStream;
                }
                case "discard" -> {
                    if (args.length == 1) {
                        CALLS.add("discard " + args[0]);
                    }
                }
                case "closeTopic" -> CALLS.add("closeTopic " + args[0]);
                case "close" -> CALLS.add("close");
                default -> {
                    // not written down
                }
            }
            return invoke(method, store, args);
        });
    }

    static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }

    static Object invoke(Method method, Object target, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
