package io.descoped.dc.application.server;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * What the application gives the constructors of its components, services and controllers, one instance per class
 * (an instance may be {@code null}), and the making of one of them with it. Thread-safe.
 */
public final class InjectionParameters {

    private final Map<Class<?>, AtomicReference<Object>> instanceMap = new ConcurrentHashMap<>();

    /**
     * Creates empty parameters.
     */
    public InjectionParameters() {
        // no parameters until they are put
    }

    /**
     * Registers an instance for a class, replacing any registered.
     *
     * @param clazz    the class
     * @param instance the instance, or {@code null}
     * @return these parameters
     */
    public InjectionParameters register(Class<?> clazz, Object instance) {
        instanceMap.put(clazz, new AtomicReference<>(instance));
        return this;
    }

    /**
     * Registers the instances of other parameters, replacing those of the same class.
     *
     * @param injectionParameters the other parameters
     */
    public void putAll(InjectionParameters injectionParameters) {
        instanceMap.putAll(injectionParameters.instanceMap);
    }

    /**
     * Creates an instance with the first public constructor whose parameter types are all registered, or with the
     * declared constructor without parameters if the class has no public constructor.
     *
     * @param clazz the class
     * @param <T>   the class's type
     * @return the instance
     * @throws IllegalStateException if no constructor fits or the constructor fails
     */
    @SuppressWarnings("unchecked") // the constructor is the class's own
    public <T> T newInstance(Class<T> clazz) {
        List<Constructor<?>> constructors = new ArrayList<>(List.of(clazz.getConstructors()));
        if (constructors.isEmpty()) {
            constructors.add(declaredWithoutParameters(clazz));
        }
        for (Constructor<?> constructor : constructors) {
            List<Object> arguments = new ArrayList<>();
            boolean determined = true;
            for (Class<?> parameterType : constructor.getParameterTypes()) {
                AtomicReference<Object> instance = instanceMap.get(parameterType);
                if (instance == null) {
                    determined = false;
                    break;
                }
                arguments.add(instance.get());
            }
            if (determined) {
                try {
                    return (T) constructor.newInstance(arguments.toArray());
                } catch (InstantiationException | IllegalAccessException | InvocationTargetException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        throw new IllegalStateException("Error creating class: " + clazz.getName() + ". Please check class visibility!");
    }

    private static <T> Constructor<T> declaredWithoutParameters(Class<T> clazz) {
        try {
            Constructor<T> declaredConstructor = clazz.getDeclaredConstructor();
            declaredConstructor.setAccessible(true);
            return declaredConstructor;
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
    }
}
