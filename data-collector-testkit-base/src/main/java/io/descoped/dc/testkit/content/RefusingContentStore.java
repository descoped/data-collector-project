package io.descoped.dc.testkit.content;

import io.descoped.dc.api.content.ContentStore;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A content store that fails at a named position, as a store that becomes unreachable, or refuses a publish over its
 * limits, does. The publish that holds the position writes the positions before it, then is refused, and so is every
 * later publish to that topic; everything else goes to the store it wraps. A run on it therefore ends with exactly
 * the positions before the named one written, and a resumed run on the wrapped store must write the rest once.
 * <p>
 * Stable, as a part of the test kit (docs/developer/testkit.md): from the first SDK release a minor version only
 * adds to it.
 */
public final class RefusingContentStore {

    private RefusingContentStore() {
    }

    /**
     * Wraps a store.
     *
     * @param contentStore the store that writes
     * @param topic        the topic to refuse
     * @param position     the first position refused
     * @return the wrapping store; closing it closes the wrapped store
     */
    public static ContentStore refusingFrom(ContentStore contentStore, String topic, String position) {
        Objects.requireNonNull(contentStore);
        Objects.requireNonNull(topic);
        Objects.requireNonNull(position);
        AtomicBoolean refusing = new AtomicBoolean();
        return (ContentStore) Proxy.newProxyInstance(ContentStore.class.getClassLoader(), new Class<?>[]{ContentStore.class},
                (proxy, method, args) -> {
                    if ("publish".equals(method.getName()) && topic.equals(args[0]) && args[1] instanceof String[] positions) {
                        List<String> list = Arrays.asList(positions);
                        int refused = list.indexOf(position);
                        if (refused >= 0 && refusing.compareAndSet(false, true) && refused > 0) {
                            contentStore.publish(topic, list.subList(0, refused).toArray(new String[0]));
                        }
                        if (refusing.get()) {
                            throw new IllegalStateException("refused from position " + position + " of " + topic);
                        }
                    }
                    try {
                        return method.invoke(contentStore, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }
}
