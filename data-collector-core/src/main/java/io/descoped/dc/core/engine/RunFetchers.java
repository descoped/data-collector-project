package io.descoped.dc.core.engine;

import io.descoped.dc.api.error.RunFailedException;
import io.descoped.dc.api.fetch.Fetcher;
import io.descoped.dc.api.fetch.FetcherContext;
import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.core.fetch.FetcherProviders;
import io.descoped.dc.core.limits.RunLimits;
import io.descoped.dc.core.util.ConfigurationMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/**
 * The fetchers of one run: each a provider gives is opened the first time a request of the run fetches through it,
 * once, with the run's {@link FetcherContext}, and every one opened is closed when the run ends. A fetcher that cannot
 * be opened fails the request, and every later request of the run through it at once, without opening it again; one
 * that fails to close is logged by its name and the class of the failure, never its message, which may hold a secret,
 * and the others are closed still. A request a fetcher makes of its own waits for the limiter of its host
 * ({@link FetcherContext#admit}), through the limits of the run, which it is given once they are made
 * ({@link #limitedBy}).
 */
public final class RunFetchers implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(RunFetchers.class);

    private final FetcherProviders providers;
    private final ConfigurationMap configuration;
    private final Settings settings;
    private final Predicate<URI> reachable;
    private final QueryRunner queries;
    // the limits of the run, given once they are made: after what can refuse the run, so a run that never starts never
    // joins a host; no fetcher is opened before
    private final AtomicReference<RunLimits> limits = new AtomicReference<>(RunLimits.NONE);
    private final Map<String, Fetcher> open = new LinkedHashMap<>();
    // the fetchers whose provider failed to open them in this run, with what the failure says
    private final Map<String, String> failed = new LinkedHashMap<>();
    private boolean closed;

    /**
     * The fetchers of a run.
     *
     * @param providers     the providers of fetchers
     * @param configuration the configuration of the worker, which a fetcher reads its own keys from
     * @param settings      the settings of the run: the timeout of an attempt, the {@code User-Agent} and the most
     *                      of a body
     * @param reachable     whether a request a fetcher makes of its own may go to a URL: dc's guard
     * @param queries       the queries of the run, with which a cost line reads the answer to such a request
     */
    public RunFetchers(FetcherProviders providers, ConfigurationMap configuration, Settings settings,
                       Predicate<URI> reachable, QueryRunner queries) {
        this.providers = providers;
        this.configuration = configuration;
        this.settings = settings;
        this.reachable = reachable;
        this.queries = queries;
    }

    /**
     * Gives the limits of the run, which the requests a fetcher makes of its own wait for; until then, and in a run
     * that has none, nothing limits them.
     *
     * @param limits the limits of the run
     */
    public void limitedBy(RunLimits limits) {
        this.limits.set(limits);
    }

    /**
     * The fetcher of a name, opened for the run the first time it is asked for.
     *
     * @param name the name of the fetcher
     * @return the fetcher
     * @throws RunFailedException when no provider gives the name, the run has ended, or the provider fails, or failed
     *                            earlier in the run, to open it
     */
    public synchronized Fetcher fetcher(String name) {
        if (closed) {
            throw new RunFailedException("The fetcher " + name + " is not opened: the run has ended");
        }
        Fetcher fetcher = open.get(name);
        if (fetcher != null) {
            return fetcher;
        }
        String failure = failed.get(name);
        if (failure != null) {
            throw new RunFailedException(failure);
        }
        FetcherProvider provider = providers.find(name)
                .orElseThrow(() -> new RunFailedException("No installed provider has the fetcher " + name));
        try {
            fetcher = Objects.requireNonNull(provider.open(context()), "the fetcher");
        } catch (RuntimeException e) {
            // the provider's message is not shown, nor kept as the cause: it may hold a value of the configuration
            failure = "The fetcher " + name + " could not be opened: it failed with " + e.getClass().getName();
            failed.put(name, failure);
            throw new RunFailedException(failure);
        }
        open.put(name, fetcher);
        return fetcher;
    }

    // the timeout of an attempt, dc's User-Agent, the most of a body, the guard, the limiter and the configuration,
    // without the keys that have no value
    private FetcherContext context() {
        Map<String, String> values = new LinkedHashMap<>();
        configuration.asMap().forEach((key, value) -> {
            if (key != null && value != null) {
                values.put(key, value);
            }
        });
        return new FetcherContext(settings.requestTimeout(), settings.headers().userAgent(), settings.maxBodyBytes(),
                reachable, new FetcherAdmission(limits::get, queries), values);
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
