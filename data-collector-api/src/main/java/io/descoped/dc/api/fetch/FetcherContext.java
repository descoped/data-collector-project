package io.descoped.dc.api.fetch;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What a fetcher is opened with, once for a run: how long an attempt may take, the {@code User-Agent} dc sends, and
 * the configuration of the worker, from which a fetcher reads keys of its own (such as the addresses of an engine it
 * talks to). A value of the configuration may be a secret: a fetcher never logs one, nor puts it in a message.
 */
public final class FetcherContext {

    private final Duration timeout;
    private final String userAgent;
    private final Map<String, String> configuration;

    /**
     * Creates the context; the configuration is copied.
     *
     * @param timeout       how long an attempt may take before dc cancels it
     * @param userAgent     the {@code User-Agent} of dc's requests
     * @param configuration the configuration of the worker, by key
     * @throws NullPointerException if any of them is {@code null}, or the configuration holds {@code null}
     */
    public FetcherContext(Duration timeout, String userAgent, Map<String, String> configuration) {
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        this.userAgent = Objects.requireNonNull(userAgent, "userAgent");
        this.configuration = Map.copyOf(Objects.requireNonNull(configuration, "configuration"));
    }

    /**
     * How long an attempt may take: dc cancels a fetch that takes longer, by interrupting its thread.
     *
     * @return the time
     */
    public Duration timeout() {
        return timeout;
    }

    /**
     * The {@code User-Agent} of dc's requests ({@code data.collector.http.user-agent}, or dc's own with the
     * operator's contact), which a fetcher that sends requests of its own sends too.
     *
     * @return the text
     */
    public String userAgent() {
        return userAgent;
    }

    /**
     * A value of the configuration.
     *
     * @param key the key
     * @return the value, or empty when the configuration has none
     */
    public Optional<String> configuration(String key) {
        return Optional.ofNullable(configuration.get(key));
    }

    /**
     * The timeout and the number of keys, never a value of the configuration: it may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "FetcherContext[timeout=" + timeout + ", configuration=" + configuration.size() + " keys]";
    }
}
