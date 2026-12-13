package io.descoped.dc.server;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.configuration.ConfigurationDuration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Collection;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * What the services do alike when the server stops: they wait a set time for the work they asked to stop, so the
 * stores are not closed under it.
 */
public final class ServerStop {

    /**
     * The setting of how long a service waits, an ISO-8601 duration.
     */
    public static final String TIMEOUT_SETTING = "data.collector.worker.stop-timeout";

    private static final Logger LOG = LoggerFactory.getLogger(ServerStop.class);

    private ServerStop() {
    }

    /**
     * How long a service waits for the work it stops. Read at start-up, so a value that is not a duration fails then,
     * not when the server stops (#45).
     *
     * @param configuration the configuration
     * @return the time, 30 seconds unless it is set
     * @throws IllegalArgumentException when the setting is not an ISO-8601 duration, or is below zero
     */
    public static Duration timeout(DynamicConfiguration configuration) {
        return ConfigurationDuration.read(TIMEOUT_SETTING, configuration.find(TIMEOUT_SETTING).orElse(null),
                Duration.ofSeconds(30));
    }

    /**
     * Waits until work that was asked to stop has ended, at most the given time for all of it.
     *
     * @param work    the work
     * @param timeout how long to wait
     */
    public static void await(Collection<? extends Future<?>> work, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        for (Future<?> future : work) {
            try {
                future.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
                return;
            } catch (TimeoutException _) {
                LOG.warn("Work was still running {} seconds after it was asked to stop", timeout.toSeconds());
                return;
            } catch (ExecutionException | CancellationException _) {
                // it has ended, which is what is waited for; its failure was logged where it happened
            }
        }
    }
}
