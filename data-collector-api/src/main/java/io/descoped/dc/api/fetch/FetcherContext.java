package io.descoped.dc.api.fetch;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * What a fetcher is opened with, once for a run: how long an attempt may take, the {@code User-Agent} dc sends, the
 * most bytes of a body dc takes, dc's guard against the addresses it must not reach, dc's host limiter for the requests
 * a fetcher makes of its own, and the configuration of the worker, from which a fetcher reads keys of its own (such as the addresses of an engine it talks to). A value of the
 * configuration may be a secret: a fetcher never logs one, nor puts it in a message.
 */
public final class FetcherContext {

    private final Duration timeout;
    private final String userAgent;
    private final long maxBodyBytes;
    private final Predicate<URI> reachable;
    private final RequestAdmission admission;
    private final Map<String, String> configuration;

    /**
     * Creates the context; the configuration is copied.
     *
     * @param timeout       how long an attempt may take before dc cancels it
     * @param userAgent     the {@code User-Agent} of dc's requests
     * @param maxBodyBytes  the most bytes of a body dc takes
     * @param reachable     whether a request of the fetcher's own may go to a URL ({@link #mayReach})
     * @param admission     dc's host limiter for a request of the fetcher's own ({@link #admit}), or
     *                      {@link RequestAdmission#UNLIMITED} where nothing limits it
     * @param configuration the configuration of the worker, by key
     * @throws NullPointerException     if any of them is {@code null}, or the configuration holds {@code null}
     * @throws IllegalArgumentException if the most bytes of a body is below 1
     */
    public FetcherContext(Duration timeout, String userAgent, long maxBodyBytes, Predicate<URI> reachable,
                          RequestAdmission admission, Map<String, String> configuration) {
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        this.userAgent = Objects.requireNonNull(userAgent, "userAgent");
        if (maxBodyBytes < 1) {
            throw new IllegalArgumentException("the most bytes of a body is below 1");
        }
        this.maxBodyBytes = maxBodyBytes;
        this.reachable = Objects.requireNonNull(reachable, "reachable");
        this.admission = Objects.requireNonNull(admission, "admission");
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
     * The most bytes of a body dc takes ({@code data.collector.http.max-body-bytes}): a fetcher that reads more of a
     * document stops and throws {@link BodyTooLargeException}, which dc treats as it treats its own {@code http}'s
     * body over the most.
     *
     * @return the number of bytes, 1 or more
     */
    public long maxBodyBytes() {
        return maxBodyBytes;
    }

    /**
     * Whether a request the fetcher makes of its own, not one dc gave it (a sub-resource a page asks for, a hop of its
     * redirect, a frame), may go to a URL: dc's guard against the addresses it must not reach, with the addresses the
     * operator allows ({@code data.collector.http.allowed-addresses}) and the hosts the text writes. A URL that is not
     * {@code http} or {@code https}, a host that is a loopback, private, link-local, shared or metadata address, or a
     * name that resolves to one or does not resolve, is refused. A request dc gives the fetcher has passed the guard
     * already. The name is resolved here, on the thread that asks: an engine that resolves it again on its own must
     * refuse those addresses too.
     *
     * @param url the URL
     * @return {@code true} when the request may go there
     */
    public boolean mayReach(URI url) {
        return url != null && reachable.test(url);
    }

    /**
     * Waits until a request the fetcher makes of its own, while it fetches an attempt dc gave it, may start at the
     * limiter of its host, as each of dc's own requests waits ({@link RequestAdmission}): a fetcher asks for each such
     * request, each hop of its redirects too, once it may go there ({@link #mayReach}), and sends it only once it is
     * admitted. It never waits for a place the attempt holds itself: a request to the attempt's own host runs under
     * the attempt's place, and one to another host takes a place there. The fetcher tells the answer, or gives the
     * place back, before its fetch returns ({@link AdmittedRequest}); a refused request is not sent, and the fetch goes
     * on without it. A wait is not on the thread that must go on handling the fetch's events: a fetcher that waits
     * for more than one request at once waits for each on a thread of its own.
     *
     * @param page   the attempt dc gave the fetcher that the request is made for
     * @param url    the URL of the request
     * @param method its method
     * @param within the longest it waits: what is left of the attempt's time, at most
     * @return the request admitted
     * @throws AdmissionRefusedException when the host blocked dc, a budget of the host is spent, or the request would
     *                                   not start within the time
     * @throws InterruptedException      when the thread is interrupted while it waits; it took nothing then
     * @throws NullPointerException      when an argument is {@code null}
     */
    public AdmittedRequest admit(FetchRequest page, URI url, String method, Duration within)
            throws AdmissionRefusedException, InterruptedException {
        Objects.requireNonNull(page, "page");
        Objects.requireNonNull(url, "url");
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(within, "within");
        return Objects.requireNonNull(admission.admit(page, url, method, within), "the request admitted");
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
     * The timeout, the most of a body and the number of keys, never a value of the configuration: it may hold a
     * secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "FetcherContext[timeout=" + timeout + ", maxBodyBytes=" + maxBodyBytes + ", configuration="
                + configuration.size() + " keys]";
    }
}
