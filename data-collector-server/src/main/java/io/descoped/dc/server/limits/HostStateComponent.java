package io.descoped.dc.server.limits;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.limits.HostStateStore;
import io.descoped.dc.api.limits.HostStateStoreInitializer;
import io.descoped.dc.application.spi.Component;
import io.descoped.dc.core.health.HostLimits;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Objects;
import java.util.ServiceConfigurationError;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Supplier;

/**
 * The server's store of host state, as a component of the application: opened when the application is made, before
 * any task runs, and given to the host limiter the tasks share, so a block and what the limiter learned of a host
 * outlive a restart of the server. It is the server's LMDB ({@code local}) unless {@code data.collector.limits.store}
 * names a provider of {@link HostStateStoreInitializer}, such as {@code postgres}, which instances of dc share: then
 * the limiter shares the budget of each host and egress ({@code data.collector.limits.egress}) with them through
 * leases renewed every {@code data.collector.limits.lease}. A store that cannot be opened, a provider that is not
 * there, a name two providers give, an installed provider that cannot be loaded (named by its class), or a setting
 * that is not of its form fails the server's start (fail closed, as an index of the integrity
 * check does). The component closes after the services have stopped, so after the tasks: what the
 * limiter learned since it was last written is written first, and the hosts no task uses are dropped from memory.
 */
@SuppressWarnings("try") // Component.close() is declared to throw Exception
public class HostStateComponent implements Component {

    /**
     * The store: {@code local}, or the name of a provider.
     */
    static final String STORE = "data.collector.limits.store";
    /**
     * The egress this instance sends from.
     */
    static final String EGRESS = "data.collector.limits.egress";
    /**
     * How often a lease is renewed.
     */
    static final String LEASE = "data.collector.limits.lease";

    private final DynamicConfiguration configuration;
    private HostStateStore store;

    /**
     * Creates the component; the store is opened when it is initialized.
     *
     * @param configuration the configuration
     */
    public HostStateComponent(DynamicConfiguration configuration) {
        this.configuration = configuration;
    }

    @Override
    public void initialize() {
        if (isOpen()) {
            return;
        }
        // the forget time is read as a run reads it, and refused before the store is opened, as the others are
        Duration forget = HostLimits.forget(configuration.find(HostLimits.FORGET).orElse(null));
        String egress = configuration.find(EGRESS).map(String::strip).orElse("");
        Duration lease = lease(configuration);
        HostStateStore opened = open(configuration);
        try {
            HostLimits.useStore(opened, forget, egress, lease);
        } catch (RuntimeException e) {
            opened.close();
            throw e;
        }
        store = opened;
    }

    // the store the configuration names: the LMDB of the server, or a provider's
    static HostStateStore open(DynamicConfiguration configuration) {
        return open(configuration, HostStateStoreInitializer::names, HostStateStoreInitializer::open);
    }

    // with the names of the providers there are, and how the provider of a name opens its store
    static HostStateStore open(DynamicConfiguration configuration, Supplier<Set<String>> installed,
                               BiFunction<String, Map<String, String>, HostStateStore> opener) {
        String name = configuration.find(STORE).map(String::strip).orElse("");
        if (name.isEmpty() || name.equals("local")) {
            return LmdbHostStateStore.open(configuration);
        }
        Set<String> names;
        try {
            names = installed.get();
        } catch (ServiceConfigurationError e) {
            // every provider is made to read its name: one that cannot be made stops the choice, named by its class
            throw new IllegalStateException(STORE + " cannot be chosen: " + e.getMessage(), e);
        }
        if (!names.contains(name)) {
            throw new IllegalArgumentException(STORE + " names no store of host state this server has; it has local"
                    + (names.isEmpty() ? "" : " and " + String.join(", ", names)));
        }
        try {
            // a setting the provider requires that is missing, or one it refuses, is named by its key in what it throws
            return opener.apply(name, configuration.asMap());
        } catch (ServiceConfigurationError e) {
            // the providers were made above, so this is a name two of them give
            throw new IllegalArgumentException(STORE + " names a store of host state that more than one provider"
                    + " on the module path has", e);
        }
    }

    // data.collector.limits.lease: an ISO-8601 duration from a millisecond to an hour, 10 seconds when it is not set
    static Duration lease(DynamicConfiguration configuration) {
        String value = configuration.find(LEASE).map(String::strip).orElse("");
        if (value.isEmpty()) {
            return Duration.ofSeconds(10);
        }
        try {
            return Duration.parse(value);
        } catch (DateTimeParseException _) {
            throw new IllegalArgumentException(LEASE + " is not an ISO-8601 duration, such as PT10S");
        }
    }

    @Override
    public boolean isOpen() {
        return store != null;
    }

    @Override
    @SuppressWarnings("unchecked") // the caller names the delegate's type
    public <R> R getDelegate() {
        return (R) Objects.requireNonNull(store);
    }

    @Override
    public void close() {
        if (store == null) {
            return;
        }
        try {
            HostLimits.releaseStore(store);
        } finally {
            store.close();
            store = null;
        }
    }
}
