package io.descoped.dc.server.limits;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.application.spi.Component;
import io.descoped.dc.core.health.HostLimits;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.Objects;

/**
 * The server's store of host state, as a component of the application: opened when the application is made, before
 * any task runs, and given to the host limiter the tasks share, so a block and what the limiter learned of a host
 * outlive a restart of the server. A store that cannot be opened fails the server's start (fail closed, as an index of
 * the integrity check does). The component closes after the services have stopped, so after the tasks: what the
 * limiter learned since it was last written is written first, and the hosts no task uses are dropped from memory.
 */
@SuppressWarnings("try") // Component.close() is declared to throw Exception
public class HostStateComponent implements Component {

    /**
     * How long after its last block a ceiling rises again.
     */
    static final String FORGET = "data.collector.limits.forget";

    private final DynamicConfiguration configuration;
    private LmdbHostStateStore store;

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
        Duration forget = forget(configuration);
        store = LmdbHostStateStore.open(configuration);
        HostLimits.useStore(store, forget);
    }

    // data.collector.limits.forget: an ISO-8601 duration above zero, 7 days when it is not set
    static Duration forget(DynamicConfiguration configuration) {
        String value = configuration.find(FORGET).map(String::strip).orElse("");
        if (value.isEmpty()) {
            return Duration.ofDays(7);
        }
        try {
            Duration forget = Duration.parse(value);
            if (!forget.isNegative() && !forget.isZero()) {
                return forget;
            }
        } catch (DateTimeParseException _) {
            // said below
        }
        throw new IllegalArgumentException(FORGET + " is not an ISO-8601 duration above zero, such as P7D");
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
