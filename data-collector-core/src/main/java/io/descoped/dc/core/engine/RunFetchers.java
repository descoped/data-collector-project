package io.descoped.dc.core.engine;

import io.descoped.dc.api.ConfigurationMap;
import io.descoped.dc.api.error.ExecutionException;
import io.descoped.dc.api.fetch.Fetcher;
import io.descoped.dc.api.fetch.FetcherContext;
import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.core.fetch.FetcherProviders;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * The fetchers of one run: each a provider gives is opened the first time a request of the run fetches through it,
 * once, with the run's {@link FetcherContext}, and every one opened is closed when the run ends. A fetcher that cannot
 * be opened fails the request, and every later request of the run through it at once, without opening it again; one
 * that fails to close is logged by its name and the class of the failure, never its message, which may hold a secret,
 * and the others are closed still.
 */
final class RunFetchers implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(RunFetchers.class);

    private final FetcherProviders providers;
    private final ConfigurationMap configuration;
    private final Settings settings;
    private final Map<String, Fetcher> open = new LinkedHashMap<>();
    // the fetchers whose provider failed to open them in this run, with what the failure says
    private final Map<String, String> failed = new LinkedHashMap<>();
    private boolean closed;

    /**
     * The fetchers of a run.
     *
     * @param providers     the providers of fetchers
     * @param configuration the configuration of the worker, which a fetcher reads its own keys from
     * @param settings      the settings of the run: the timeout of an attempt and the {@code User-Agent}
     */
    RunFetchers(FetcherProviders providers, ConfigurationMap configuration, Settings settings) {
        this.providers = providers;
        this.configuration = configuration;
        this.settings = settings;
    }

    /**
     * The fetcher of a name, opened for the run the first time it is asked for.
     *
     * @param name the name of the fetcher
     * @return the fetcher
     * @throws ExecutionException when no provider gives the name, the run has ended, or the provider fails, or failed
     *                            earlier in the run, to open it
     */
    synchronized Fetcher fetcher(String name) {
        if (closed) {
            throw new ExecutionException("The fetcher " + name + " is not opened: the run has ended");
        }
        Fetcher fetcher = open.get(name);
        if (fetcher != null) {
            return fetcher;
        }
        String failure = failed.get(name);
        if (failure != null) {
            throw new ExecutionException(failure);
        }
        FetcherProvider provider = providers.find(name);
        if (provider == null) {
            throw new ExecutionException("No provider gives the fetcher " + name);
        }
        try {
            fetcher = Objects.requireNonNull(provider.open(context()), "the fetcher");
        } catch (RuntimeException e) {
            // the provider's message is not shown, nor kept as the cause: it may hold a value of the configuration
            failure = "The fetcher " + name + " could not be opened: it failed with " + e.getClass().getName();
            failed.put(name, failure);
            throw new ExecutionException(failure);
        }
        open.put(name, fetcher);
        return fetcher;
    }

    // the timeout of an attempt, dc's User-Agent and the configuration, without the keys that have no value
    private FetcherContext context() {
        Map<String, String> values = new LinkedHashMap<>();
        configuration.asMap().forEach((key, value) -> {
            if (key != null && value != null) {
                values.put(key, value);
            }
        });
        return new FetcherContext(settings.requestTimeout(), settings.userAgent(), values);
    }

    /**
     * Closes every fetcher the run opened; none is opened after.
     */
    @Override
    public synchronized void close() {
        closed = true;
        open.forEach((name, fetcher) -> {
            try {
                fetcher.close();
            } catch (RuntimeException e) {
                LOG.warn("The fetcher {} failed to close with {}", name, e.getClass().getName());
            }
        });
        open.clear();
    }
}
