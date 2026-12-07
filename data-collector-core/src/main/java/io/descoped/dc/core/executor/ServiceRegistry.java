package io.descoped.dc.core.executor;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

/**
 * The thread-safe implementation of {@link Services}; a service may be {@code null}.
 */
final class ServiceRegistry implements Services {

    private final Map<Class<?>, AtomicReference<Object>> instanceMap = new ConcurrentHashMap<>();

    @Override
    public <R> boolean contains(Class<R> clazz) {
        return instanceMap.containsKey(clazz);
    }

    @SuppressWarnings("unchecked") // the service registered for a class is of that class
    @Override
    public <R> R get(Class<R> clazz) {
        AtomicReference<Object> service = instanceMap.get(clazz);
        return service == null ? null : (R) service.get();
    }

    @Override
    public Map<Class<?>, Object> asMap() {
        return instanceMap.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, value -> value.getValue().get()));
    }

    @Override
    public <R> Services register(Class<R> clazz, Object instance) {
        instanceMap.put(clazz, new AtomicReference<>(instance));
        return this;
    }
}
