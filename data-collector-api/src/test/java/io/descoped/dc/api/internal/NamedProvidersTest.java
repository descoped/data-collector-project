package io.descoped.dc.api.internal;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class NamedProvidersTest {

    // a service, as a content store initializer is: a name, the keys it requires, what it makes
    interface Store {
        String name();

        default Set<String> keys() {
            return Set.of();
        }
    }

    record Memory(String name) implements Store {
    }

    record Remote(String name) implements Store {
        @Override
        public Set<String> keys() {
            return Set.of("remote.url");
        }
    }

    static final class Broken implements Store {
        @Override
        public String name() {
            return "broken";
        }
    }

    record Found<P>(Class<? extends P> type, Supplier<P> made) implements ServiceLoader.Provider<P> {
        @Override
        public P get() {
            return made.get();
        }
    }

    static List<ServiceLoader.Provider<Store>> found(Store... stores) {
        return List.of(stores).stream()
                .<ServiceLoader.Provider<Store>>map(store -> new Found<>(store.getClass(), () -> store))
                .toList();
    }

    // a provider whose constructor fails, as ServiceLoader reports it
    static ServiceLoader.Provider<Store> failing() {
        return new Found<>(Broken.class, () -> {
            throw new ServiceConfigurationError("Provider " + Broken.class.getName() + " could not be instantiated",
                    new IllegalStateException("the constructor opened a connection and it failed"));
        });
    }

    static Store open(String wanted, Map<String, String> configuration, List<ServiceLoader.Provider<Store>> found) {
        return NamedProviders.open(Store.class, Store::name, Store::keys, (store, _) -> store, wanted, configuration,
                found);
    }

    @Test
    void thatTheProviderOfTheNameIsChosen() {
        Store memory = new Memory("memory");
        assertSame(memory, open("memory", Map.of(), found(new Remote("remote"), memory)));
        assertEquals(Set.of("memory", "remote"),
                NamedProviders.names(Store.class, Store::name, found(new Remote("remote"), memory)));
    }

    @Test
    void thatANameNoProviderHasOrAMissingKeyIsRefused() {
        IllegalArgumentException none = assertThrows(IllegalArgumentException.class,
                () -> open("disk", Map.of(), found(new Memory("memory"))));
        assertEquals("No provider named 'disk'; available: [memory]", none.getMessage());

        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class,
                () -> open("remote", Map.of(), found(new Remote("remote"))));
        assertEquals("Provider 'remote' is missing configuration: [remote.url]", missing.getMessage());

        IllegalArgumentException blank = assertThrows(IllegalArgumentException.class,
                () -> open(" ", Map.of(), found(new Memory("memory"))));
        assertEquals("name is blank", blank.getMessage());
        NullPointerException absent = assertThrows(NullPointerException.class,
                () -> open(null, Map.of(), found(new Memory("memory"))));
        assertEquals("name", absent.getMessage());
    }

    @Test
    void thatTwoProvidersOfOneNameAreRefusedWithTheirClasses() {
        ServiceConfigurationError twice = assertThrows(ServiceConfigurationError.class,
                () -> open("memory", Map.of(), found(new Memory("memory"), new Remote("memory"))));
        assertEquals("More than one provider of " + Store.class.getName() + " is named 'memory': ["
                + Memory.class.getName() + ", " + Remote.class.getName() + "]", twice.getMessage());
    }

    // fail closed: a broken provider stops the choice of any other, and the error names its class, not the cause's text
    @Test
    void thatABrokenProviderStopsTheChoiceNamingItsClass() {
        String expected = "The provider " + Broken.class.getName() + " of " + Store.class.getName()
                + " cannot be loaded: it failed with java.lang.IllegalStateException";
        List<ServiceLoader.Provider<Store>> found = List.of(found(new Memory("memory")).getFirst(), failing());

        ServiceConfigurationError opened = assertThrows(ServiceConfigurationError.class,
                () -> open("memory", Map.of(), found));
        assertEquals(expected, opened.getMessage());
        ServiceConfigurationError listed = assertThrows(ServiceConfigurationError.class,
                () -> NamedProviders.names(Store.class, Store::name, found));
        assertEquals(expected, listed.getMessage());
    }

    @Test
    void thatAProviderWhoseNameFailsIsNamedByItsClass() {
        ServiceLoader.Provider<Store> failingName = new Found<>(Broken.class, () -> new Store() {
            @Override
            public String name() {
                throw new UnsupportedOperationException("no name");
            }
        });
        ServiceConfigurationError error = assertThrows(ServiceConfigurationError.class,
                () -> open("memory", Map.of(), List.of(failingName)));
        assertEquals("The provider " + Broken.class.getName() + " of " + Store.class.getName()
                + " cannot be loaded: it failed with java.lang.UnsupportedOperationException", error.getMessage());
    }
}
