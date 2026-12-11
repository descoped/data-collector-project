package io.descoped.dc.core.engine;

import io.descoped.dc.api.error.ExecutionException;
import io.descoped.dc.api.fetch.BodyTooLargeException;
import io.descoped.dc.api.fetch.FetchFailedException;
import io.descoped.dc.api.fetch.FetchInfo;
import io.descoped.dc.api.fetch.FetchRequest;
import io.descoped.dc.api.fetch.Fetcher;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Cost;
import io.descoped.dc.api.model.api.Fetch;
import io.descoped.dc.api.model.api.HeaderRead;
import io.descoped.dc.api.model.api.Method;
import io.descoped.dc.api.model.api.Retry;
import io.descoped.dc.api.model.api.Signer;
import io.descoped.dc.api.model.api.UnitBudget;
import io.descoped.dc.api.signing.SignedRequest;
import io.descoped.dc.core.crawl.CanonicalUrl;
import io.descoped.dc.core.credential.CredentialStore;
import io.descoped.dc.core.document.DecodingBodyHandler;
import io.descoped.dc.core.document.DocumentKind;
import io.descoped.dc.core.document.FileBodyHandler;
import io.descoped.dc.core.document.MemoryBodyHandler;
import io.descoped.dc.core.document.ResponseRefusedException;
import io.descoped.dc.core.document.TempFileBodyHandler;
import io.descoped.dc.core.http.AddressGuard;
import io.descoped.dc.core.http.BodyHandler;
import io.descoped.dc.core.http.Client;
import io.descoped.dc.core.http.Headers;
import io.descoped.dc.core.http.Request;
import io.descoped.dc.core.http.Response;
import io.descoped.dc.core.limits.Answer;
import io.descoped.dc.core.limits.BudgetHeaders;
import io.descoped.dc.core.limits.HostBlockedException;
import io.descoped.dc.core.limits.Outcome;
import io.descoped.dc.core.limits.Outcomes;
import io.descoped.dc.core.limits.Renewals;
import io.descoped.dc.core.limits.RetryAfter;
import io.descoped.dc.core.limits.RunLimits;
import io.descoped.dc.core.limits.Signals;
import io.descoped.dc.core.security.Masking;
import io.descoped.dc.core.signing.RequestSigning;
import io.descoped.dc.core.value.SecretText;
import io.descoped.dc.core.value.Values;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Sends one request of a function: the headers (the source's, filled in from the specification's parameters, or else
 * the worker's as given, then those
 * of the request's login ({@link Logins}), then the request's own, filled in), the URL filled in, and, when it then
 * starts with {@code /}, after the source's URL, the body made once. An attempt that
 * fails (no answer in time, a refused connection, an answer {@code accept} does not take) is tried again after a nap,
 * up to the configured count; then the request fails with "No response received", the last failure its cause. With
 * {@code retry while}, the request is sent again after the rule's wait while its answer has the rule's status, with no
 * limit. A request whose answer does not come in time is cancelled. Every wait ends when the thread is interrupted,
 * and an interrupted attempt is not tried again.
 * <p>
 * The credentials of the source go only to the origins they are for ({@link Origins}): the source's headers (or the
 * worker's in their place) and its signer only to the origin of the source's URL; a login's headers to that origin and
 * to those the login lists. A request that names a login and goes to another origin fails before it is sent, and so
 * does one signed by a signer of its own that does not go to the source's origin; any other request to another origin
 * is sent with its own headers alone. A specification without a source sends the worker's headers with every request.
 * A request of a login goes where it says and carries its own lines alone: its headers, its body and its own signer,
 * and the headers of the login it names, which go to that login's origins only, never the source's headers, the
 * worker's or the source's signer. An {@code oauth} login's requests (its issuer's metadata and its token endpoint)
 * go the same way.
 * <p>
 * A signer ({@code signed by}, the request's own or else the source's) is called before each attempt, after the
 * attempt has its place among those the source allows, with the request as it will be sent; the headers it gives are
 * added after every other header. A signer that fails fails the request at once, with no more attempts.
 * <p>
 * Every attempt passes the limiter of its host ({@link RunLimits}) before it is sent, and holds a place there until
 * its answer is in or it is given up; its answer is told to the limiter as its kind ({@link Outcomes}), whatever
 * {@code accept} and {@code retry while} make of it, read with the signals the text gives the host
 * ({@code busy when status}, {@code blocked when status}, {@code blocked when body under}). A {@code 429}, a
 * {@code 503} or a status the text says is busy, that neither {@code accept} nor {@code retry while} takes, is a busy
 * source: with a {@code Retry-After} (seconds or an HTTP date) the limiter pauses
 * the host until then, and the next attempt waits for that at the limiter; a wait longer than
 * {@code data.collector.http.retry-after.max} fails the request at once, saying so. Without one, the request backs
 * off, from {@code data.collector.http.backoff.first}, doubled after each attempt, to
 * {@code data.collector.http.backoff.max}, each wait between none and all of that (full jitter). Either wait is in
 * place of the nap, and the attempt counts as every other. A failed attempt is tried again only when the host's retry
 * budget allows; a refused retry fails the request, saying so. An answer that is a block page ({@code cf-mitigated},
 * HTML to a request that accepts only JSON or XML, a status or a size the text says is a block) fails the request at
 * once, and the host's later attempts fail
 * while the block holds ({@link HostBlockedException}); a {@code 401} that renews the request's login is the login's
 * expiry, no refusal of the host, while one after the login was renewed is a refusal.
 * <p>
 * <b>Redirects.</b> The client follows none: dc follows a {@code 301}, {@code 302}, {@code 303}, {@code 307} or
 * {@code 308} with a {@code Location} that neither {@code accept} nor {@code retry while} takes, one hop at a time,
 * the {@code Location} resolved against the URL of the hop it answered (RFC 9110 15.4): a {@code 303}, and a
 * {@code 301} or {@code 302} after a {@code post}, becomes a {@code get} without the body; a {@code 307} and a
 * {@code 308} keep the method and the body. At most {@code data.collector.http.redirects.max} hops (10; 0 follows none,
 * and the redirect is the answer); a hop past them, one back to a URL of the chain, one from {@code https} to
 * {@code http} and a {@code Location} that is no http URL fail the request, with a {@code redirect.*} message that
 * names origins only. Each hop is an exchange of its own: it takes a place at the gate of its own host, with the
 * run's limits for that host, its answer is told to that host's limiter, and its address is checked by the
 * {@link AddressGuard}, the first hop too: a host the text writes ({@link Origins#named}) is the author's, and only a
 * metadata address is refused there; a host a value fills in, or a redirect leads to, is refused on any address dc
 * must not reach. A failure on any hop fails the attempt,
 * and the next attempt starts again at the request's own URL, within the retry budget of the host that failed. A hop
 * carries what the hop before it carried that may go to its origin: the source's (or the worker's) headers and the
 * signer, which signs it anew, only to the request's own origin; the login's session to the login's origins; a header
 * line of the request's own that is secret by its name only to the request's origin, one that reads a secret only to
 * an origin the secret is bound to, and one that holds a setting or a call and reads no secret only to the request's
 * origin. What is left out is logged once a hop, by name and with the origin; a hop that
 * would carry a secret in what cannot be left out (a body a {@code 307} or {@code 308} keeps, a URL that repeats the
 * request's path and query, the options of a fetcher) to an origin the secret is not bound to fails the request before
 * it is sent. A fetcher of a provider follows no redirect: one it gives is followed with the same fetcher. The cookies
 * each hop of a login's request is given are the login's. Requests dc makes itself for an {@code oauth} login follow
 * none. The manifest keeps the URL the request asked for, with the URL of the answer and the count of hops. A URL of
 * the answer at another origin than the request's (a pre-signed download, whose signature in its path or its query
 * works as a credential while it lasts) is stored and shown by its origin alone, {@code https://host/****}: in the
 * manifest, the logs, a failure and {@code /health}. A crawl's request keeps it whole: it is the document's identity, a
 * crawl follows a redirect only within its scope, and a recrawl reads it back.
 * <p>
 * <b>The headers dc adds</b> to a hop when the source's header lines (or the worker's), the login's, the request's own
 * and the signer give none of that name: {@code Accept-Encoding} (to {@code http} alone: a fetcher of a provider
 * decodes for itself), {@code User-Agent} and, when the configuration names languages,
 * {@code Accept-Language} ({@link io.descoped.dc.core.http.HeaderDefaults}), and {@code Accept}, from what reads the
 * answer ({@link AcceptDefaults}; {@code application/json} for a request dc makes for an {@code oauth} login). A hop
 * that leaves out the source's headers or the login gets the default in place of a header they set. A signer reads
 * them with every other header. A dry run shows the headers the text gives, and is told what dc would add. The
 * limiter never reads a block page by an {@code Accept} dc added, only by one the text or a signer gives.
 * <p>
 * <b>The body</b> of every answer of {@code http}, of each hop too, is decoded from its content coding ({@code gzip}
 * or {@code deflate}, which dc asks for with {@code Accept-Encoding} when the text sets none) as it arrives, and counted
 * decoded: at most {@code data.collector.http.max-body-bytes} of a body held in memory,
 * {@code data.collector.http.max-stream-bytes} of one written to the file of an item stream, and 1 MiB of an answer to
 * a request of a login. A body over the most, or with another coding, fails the request at once
 * ({@link ResponseRefusedException}). A fetcher of a provider decodes for itself, and what it gives is held to the same
 * most. The kind of the document ({@link DocumentKind}) is decided from the answer's content type.
 * <p>
 * A request with a login that is answered {@code 401}, which neither its {@code accept} nor its {@code retry while}
 * takes, renews the login and is sent again once with the new headers, which is not an attempt of its own; a second
 * {@code 401} is the request's failure, at once, as is a login that fails.
 * <p>
 * A {@code put} sends its body as a {@code post} does; a {@code delete} sends none. The body of a {@code get} that
 * splits an item stream goes to a temporary file, which is deleted when the request fails; otherwise the function
 * that fetched it deletes it when its steps end ({@link Fetched#deleteFile()}). Each failed attempt is told
 * ({@link EngineEvents#attemptFailed}), each attempt that is tried again, and the end of the request; a {@code get}
 * that fails tells that too.
 * <p>
 * A request fetches through {@code http}, dc's own fetcher, the {@link Client}, unless it names another
 * ({@code fetch with}): then each attempt is given to that fetcher of the run ({@link RunFetchers}) as a
 * {@link FetchRequest}, with the request's method, URL, body, the values of the options and its own headers only:
 * neither the source's headers nor the worker's go to such a fetcher, as no login and no signer does, so no secret of
 * the source reaches it. Everything around the attempt is as for {@code http}: the source's limits, the waits and the
 * attempts. A fetcher's attempt that takes longer than the request timeout is cancelled, its thread interrupted, and a
 * file it still gives after is deleted. A fetch without a status is a success: {@code accept}, {@code retry while}, a
 * busy source's wait and a login's {@code 401} act only on a fetch with one. A request through another fetcher that a
 * signer would sign, the source's, or with a secret header of its own, fails before it is sent; so does every request
 * through a fetcher that could not be opened in the run, without another attempt. What a fetch gives is recorded as {@link FetchInfo}: for {@code http} as before, the status
 * and the masked headers; for another fetcher its name, the URL it ended at, its status when it has one and what it
 * reports.
 * <p>
 * In a dry run each request made is told to the {@link Rehearsal} with its URL as the dry run shows it: each name that
 * is secret, each setting and each call of a function written as the mask, in the source's URL too. No signer is
 * called in a dry run: each header the signer adds is told as the mask. No fetcher is called in a dry run either: the
 * saved response is the answer of a request whatever it fetches through. A saved response that is a redirect dc would
 * follow is told to the rehearsal by the origin it leads to, and fails the request: a dry run follows nothing.
 * <p>
 * The requests dc makes itself for an {@code oauth} login, to the metadata of its issuer and to its token endpoint
 * ({@link #sendForOAuth}), are tried {@value #OAUTH_ATTEMPTS} times at most, and again only after a {@code 429}, a
 * {@code 5xx} other than {@code 501}, or a failure without an answer: each waits as a busy source's attempt does (its
 * {@code Retry-After}, else the back-off) and needs the host's retry budget. Any other answer its {@code accept} does not
 * take fails it at once ({@link RefusedAnswerException}): a refused grant is final. Each attempt is made from new
 * values, so a grant is signed again for each, and a token endpoint never gets the same bytes twice. A token request of
 * the refresh token grant ({@link Refreshing}) is tried again only after a {@code 429} or a {@code 503}, waits at most
 * {@link Renewals#LONGEST_WAIT}, and checks before each attempt that it still holds the lock of its renewal: no answer
 * or another {@code 5xx} fails it, as the issuer may have used the refresh token.
 */
public final class RequestSender {

    private static final Logger LOG = LoggerFactory.getLogger(RequestSender.class);
    private static final int UNAUTHORIZED = 401;
    private static final int MOVED = 301;
    private static final int FOUND = 302;
    private static final int SEE_OTHER = 303;
    // the redirects dc follows (RFC 9110 15.4): 301, 302, 303, 307 and 308
    private static final Set<Integer> REDIRECTS = Set.of(MOVED, FOUND, SEE_OTHER, 307, 308);
    private static final int TOO_MANY_REQUESTS = 429;
    private static final int UNAVAILABLE = 503;
    private static final int NOT_IMPLEMENTED = 501;
    /**
     * The most attempts of a request dc makes itself for an {@code oauth} login.
     */
    static final int OAUTH_ATTEMPTS = 3;
    private static final String USER_AGENT = "User-Agent";
    private static final String ACCEPT_LANGUAGE = "Accept-Language";
    private static final String CONTENT_TYPE = "Content-Type";
    private static final String ACCEPT = "Accept";
    private static final String ACCEPT_ENCODING = "Accept-Encoding";
    private static final String COOKIE = "Cookie";
    private static final String WWW_AUTHENTICATE = "WWW-Authenticate";
    // the code of a redirect that would carry a secret where it may not go
    private static final String REDIRECT_SECRET = "redirect.secret";
    // the bytes of an answer the limiter reads to tell an HTML page
    private static final int FIRST_BYTES = 512;
    // the most of an answer to a request of a login: its tokens and metadata are small
    private static final long LOGIN_MAX_BYTES = 1L << 20;

    private final Client client;
    private final Settings settings;
    // the URL of the source, filled in, or null when the specification has none
    private final String source;
    private final Map<String, List<Value>> sourceHeaders;
    private final Signer sourceSigner;
    // the specification's parameters, which the source's headers read
    private final Map<String, Object> parameters;
    private final Map<String, List<String>> workerHeaders;
    private final Values values;
    private final RequestBodies bodies;
    private final QueryRunner queries;
    private final Logins logins;
    private final Credentials credentials;
    private final EngineEvents events;
    private final Shown shown;
    // the names each function makes secret, which a URL shown or stored masks
    private final Secrets secrets;
    private final RunLimits limits;
    // the fetchers of the run, or null in a dry run, which calls none
    private final RunFetchers fetchers;
    // the guard against addresses dc must not reach, which every hop of every request passes before it is sent
    private final AddressGuard guard;

    /**
     * What a dry run is told of each request: the rehearsal, the source's URL as it is shown, and which names are
     * secret in each function.
     *
     * @param rehearsal the rehearsal
     * @param source    the URL of the source, masked, or {@code null} when the specification has none
     * @param secrets   the secrets
     */
    record Shown(Rehearsal rehearsal, String source, Secrets secrets) {
    }

    /**
     * Where the credentials of a run go, and what signs a request.
     *
     * @param origins      the origins the credentials are for
     * @param sourceSigner the signer of every request to the source's origin, or {@code null}
     * @param signing      what calls a signer
     * @param secrets      the origins each secret is bound to, which a request that reads it must go to
     */
    record Credentials(Origins origins, Signer sourceSigner, RequestSigning signing, CredentialStore secrets) {
    }

    RequestSender(Client client, Settings settings, String source, Map<String, List<Value>> sourceHeaders,
                  Map<String, Object> parameters, Map<String, List<String>> workerHeaders, Values values,
                  RequestBodies bodies, QueryRunner queries, Logins logins, Credentials credentials,
                  EngineEvents events, Shown shown, RunLimits limits, RunFetchers fetchers, AddressGuard guard,
                  Secrets secrets) {
        this.client = client;
        this.settings = settings;
        this.source = source;
        this.sourceHeaders = sourceHeaders;
        this.sourceSigner = credentials.sourceSigner();
        this.parameters = parameters;
        this.workerHeaders = workerHeaders;
        this.values = values;
        this.bodies = bodies;
        this.queries = queries;
        this.logins = logins;
        this.credentials = credentials;
        this.events = events;
        this.shown = shown;
        this.limits = limits;
        this.fetchers = fetchers;
        this.guard = guard;
        this.secrets = secrets;
    }

    /**
     * Sends a request of a function.
     *
     * @param function  the function
     * @param accept    the {@code Accept} dc sends when the text sets none ({@link AcceptDefaults})
     * @param variables its variables
     * @param retry     the {@code retry while} rule it follows, or {@code null}
     * @param toFile    whether the body goes to a temporary file, for an item stream
     * @return the answer, accepted
     */
    Fetched send(io.descoped.dc.api.model.api.Request function, String accept, Map<String, Object> variables, Retry retry,
                 boolean toFile) {
        return send(function, accept, variables, retry, toFile, null);
    }

    /**
     * Sends a request of a journey by requests, as a request function's: with the source's headers and signer when it
     * goes to the source, and the session of the login it names. Each attempt passes the limiter of its host, the
     * address guard and the redirects, as every request of the run does.
     *
     * @param function  the request, as a function of the journey's id
     * @param accept    the {@code Accept} dc sends when the text sets none ({@link AcceptDefaults})
     * @param variables its variables: the specification's parameters and the next values of the requests before it
     * @param retry     the {@code retry while} rule it follows, or {@code null}
     * @return the answer, accepted, its body in memory
     */
    Fetched sendForJourney(io.descoped.dc.api.model.api.Request function, String accept,
                           Map<String, Object> variables, Retry retry) {
        return send(function, accept, variables, retry, false, null);
    }

    /**
     * Sends a request of a login, with its own lines alone, the headers of the login it names, if any, and the cookies
     * the login's requests before it were given, when it goes to one of the login's origins.
     *
     * @param function  the request, as a function
     * @param accept    the {@code Accept} dc sends when the text sets none ({@link AcceptDefaults})
     * @param variables its variables
     * @param retry     the {@code retry while} rule it follows, or {@code null}
     * @param cookies   the cookies of the login, so far
     * @return the answer, accepted
     */
    Fetched sendForLogin(io.descoped.dc.api.model.api.Request function, String accept, Map<String, Object> variables,
                         Retry retry, LoginCookies cookies) {
        return send(function, accept, variables, retry, false, cookies);
    }

    /**
     * Sends a request dc makes itself for an {@code oauth} login: the metadata of its issuer, or a grant to its token
     * endpoint. It has its own lines alone and no login, and its values are made new for each attempt, so that a grant
     * or a client assertion is signed again for each. It goes through a client of its own when one is given: one that
     * offers the login's certificate bundle in TLS ({@code client tls}).
     *
     * @param function   the request, as a function
     * @param attempts   what gives its variables and its form, for each attempt
     * @param via        the client it is sent with, or {@code null} for the run's
     * @param refreshing the renewal of a refresh token the request is, or {@code null} for any other
     * @return the answer, accepted
     * @throws RefusedAnswerException when it is answered with a status that is not tried again
     */
    Fetched sendForOAuth(io.descoped.dc.api.model.api.Request function, Supplier<OAuthAttempt> attempts,
                         Client via, Refreshing refreshing) {
        OAuthAttempt attempt = attempts.get();
        Prepared prepared = prepare(function, AcceptDefaults.JSON, attempt.variables(), true, attempt.form());
        prepared.via = via;
        return fetch(prepared, first(prepared, null), null, null, null, attempts, refreshing);
    }

    /**
     * What one attempt of a request dc makes for an {@code oauth} login is made of.
     *
     * @param variables the variables of the request
     * @param form      the form of a token request, encoded, which is sent as its body and wiped when the attempt is
     *                  over; {@code null} for a request without one
     */
    record OAuthAttempt(Map<String, Object> variables, byte[] form) {

        /**
         * Whether another attempt has the same variables and form; the form, which holds secrets, is compared in
         * constant time.
         *
         * @param other the other
         * @return {@code true} when it has
         */
        @Override
        public boolean equals(Object other) {
            return other instanceof OAuthAttempt that && Objects.equals(variables, that.variables)
                    && (form == null ? that.form == null : that.form != null && MessageDigest.isEqual(form, that.form));
        }

        /**
         * The hash of the variables alone, never of the form.
         *
         * @return the hash
         */
        @Override
        public int hashCode() {
            return Objects.hashCode(variables);
        }

        /**
         * Shows that there is one, never a variable or the form.
         *
         * @return the text
         */
        @Override
        public String toString() {
            return "OAuthAttempt";
        }
    }

    /**
     * How a request of a crawl is sent: its every answer is its answer, unless it is busy or fails (a {@code 429}, a
     * {@code 5xx}, none), which is tried again as any request's is; a redirect is followed whatever the status, each
     * hop only where the crawl allows it, and at most the hops given; a {@code 401} renews the crawl's login once.
     *
     * @param hop       the code of a redirect to a URL that the crawl refuses, {@value #LEFT_SCOPE} or
     *                  {@value #DISALLOWED}, which fails the request; {@code null} for a URL it may lead to
     * @param redirects the least of the most hops the request follows: it follows the larger of this and
     *                  {@code data.collector.http.redirects.max}
     * @param sized     whether the limiter reads the size of its answer ({@code blocked when body under}): a
     *                  document's answer, not a {@code robots.txt}'s or a sitemap's
     * @param head      whether it is sent as a {@code HEAD}, each hop too: the question a crawl that renders asks
     *                  before it renders, whose answer has no body
     * @param conditions the headers a recrawl asks with, at the one URL they were given for, or {@code null}
     */
    record Crawling(Function<String, String> hop, int redirects, boolean sized, boolean head,
                    Conditions conditions) {

        Crawling(Function<String, String> hop, int redirects, boolean sized, boolean head) {
            this(hop, redirects, sized, head, null);
        }

        // the same, asked with the conditions, or as it is without
        Crawling conditional(Conditions given) {
            return given == null ? this : new Crawling(hop, redirects, sized, head, given);
        }
    }

    /**
     * The conditions of a conditional request (RFC 9110 13): {@code If-None-Match} and {@code If-Modified-Since}, with
     * what the source said of a representation. They are of the representation of one URL, so they go with the hop
     * to that URL and no other.
     *
     * @param url     the canonical URL whose representation they are of
     * @param headers the headers, by name
     */
    record Conditions(String url, Map<String, String> headers) {
    }

    private static final Set<String> CONDITIONS = Set.of("if-none-match", "if-modified-since");

    /**
     * Whether the text, or the worker, writes a condition of its own for the requests to the source: then dc adds none,
     * and a {@code 304} is not an answer to dc's.
     *
     * @return {@code true} when it does
     */
    boolean writesConditions() {
        return Stream.concat(sourceHeaders.keySet().stream(), workerHeaders.keySet().stream())
                .anyMatch(name -> CONDITIONS.contains(name.toLowerCase(Locale.ROOT)));
    }

    /**
     * The code of a redirect of a crawl's request that leaves what the crawl allows.
     */
    static final String LEFT_SCOPE = "crawl.left-scope";

    /**
     * The code of a redirect of a crawl's request to a URL its {@code robots.txt} disallows, with no override.
     */
    static final String DISALLOWED = "crawl.disallowed";

    /**
     * Sends a request of a crawl ({@link Crawling}).
     *
     * @param function  the request, as a function, whose URL is a template that reads a variable
     * @param variables the variable its URL reads, the URL: a URL of a crawl is never read as a template
     * @param accept    the {@code Accept} dc sends when the text sets none
     * @param crawling  how the crawl sends it
     * @param toFile    whether the body goes to a temporary file
     * @return the answer
     */
    Fetched sendForCrawl(io.descoped.dc.api.model.api.Request function, Map<String, Object> variables, String accept,
                         Crawling crawling, boolean toFile) {
        Prepared prepared = null;
        try {
            prepared = prepare(function, accept, variables, false);
            prepared.crawling = crawling;
            Logins.Session session = function.login() == null ? null : logins.session(function.login(), this);
            Request request = first(prepared, session);
            return fetch(prepared, request, session, null, toFile
                    ? new TempFileBodyHandler(settings.maxStreamBytes(), Settings.MAX_STREAM_BYTES) : null, null);
        } catch (RuntimeException e) {
            events.getFailed(prepared == null ? "" : Masking.url(prepared.shown(prepared.url)), e);
            throw e;
        }
    }

    /**
     * Whether a request of a connector may go to a URL with the ask's login: with the block's login, or none, a path
     * after the source's URL, or an absolute URL at the origin of the source's URL or at one the login lists with
     * {@code for}; with another login of the block, which a slot names, only an absolute URL at an origin that login
     * lists, never the source's ({@code Origins.ofItsOwnOnly}).
     *
     * @param login the id of the ask's login, or {@code null}
     * @param url   the URL as the walk gave it
     * @return whether it may
     */
    boolean connectorMayGo(String login, String url) {
        if (url.startsWith("/")) {
            return source != null && (login == null || credentials.origins().sourceTakes(login));
        }
        return login == null ? credentials.origins().toSource(url) : credentials.origins().forLogin(login, url);
    }

    /**
     * Sends a request a connector's walk asked for, as a function of the connector with no steps: its method, its URL
     * and each header's value given as a variable, so no value of the walk is read as a template, its body as the
     * walk gave it, the connector's login, and the source's headers and signer on the source's origin. A {@code HEAD}
     * is sent as a {@code get} that asks for the headers alone.
     *
     * @param function the request, a function of the connector, whose URL and header values read the variables
     * @param variables the pieces of the URL and the values of its headers
     * @param hidden    the variables that hold what a setting or a call of the connector's block gave, which a log, a
     *                  message and the health output show masked, as they show a request function's
     * @param hiddenHeaders the headers with such a value, which the manifest masks and no redirect carries to another
     *                  origin
     * @param head      whether it is a {@code HEAD}
     * @param body      the body of a {@code post}, or {@code null}
     * @param toFile    whether the body goes to a temporary file, at most {@code data.collector.http.max-stream-bytes}
     * @return the answer
     */
    Fetched sendForConnector(io.descoped.dc.api.model.api.Request function, Map<String, Object> variables,
                             Set<String> hidden, Set<String> hiddenHeaders, boolean head, RequestBodies.Body body,
                             boolean toFile) {
        Prepared prepared = null;
        try {
            prepared = prepare(function, AcceptDefaults.ANY, variables, false, body);
            prepared.head = head;
            prepared.hidden = Set.copyOf(hidden);
            prepared.masking = settings.masking().withSecretHeaders(hiddenHeaders);
            Logins.Session session = function.login() == null ? null : logins.session(function.login(), this);
            Request request = first(prepared, session);
            return fetch(prepared, request, session, null, toFile
                    ? new TempFileBodyHandler(settings.maxStreamBytes(), Settings.MAX_STREAM_BYTES) : null, null);
        } catch (RuntimeException e) {
            if (function.method() == Method.GET) {
                events.getFailed(prepared == null ? "" : Masking.url(prepared.shown(prepared.url)), e);
            }
            throw e;
        }
    }

    /**
     * A token request of the refresh token grant, which must never send a refresh token the issuer may have taken:
     * it is tried again only after a {@code 429} or a {@code 503}, which a server gives before it processes a request;
     * no answer, or another {@code 5xx}, fails it, as the refresh token may have been used. Its waits are at most
     * {@link Renewals#LONGEST_WAIT}, a {@code Retry-After} that asks for longer fails it, and before each attempt it
     * checks that it still holds the lock of its renewal.
     *
     * The token request of an authorization code, and of a refresh token held in memory, is sent the same way: the
     * code, or the token, may have been used.
     *
     * @param used what the issuer may have used, for a failure: {@code the refresh token 'name'}, never a value
     * @param lock the lock of the renewal, or {@code null} for a code or a refresh token only this run holds
     */
    record Refreshing(String used, Renewals.Held lock) {
    }

    /**
     * What a log may say of the failure of a request: the class of the failure and of each cause, and the reason a
     * fetcher gave with a {@link FetchFailedException}, which it wrote itself; never another message, which may hold a
     * URL's query or a part of a document.
     *
     * @param failure the failure
     * @return the text, such as {@code ExecutionException <- FetchFailedException: The browser answered ...}
     */
    static String failure(Throwable failure) {
        // the most characters of a fetcher's reason that a log shows
        int most = 300;
        StringBuilder text = new StringBuilder();
        Set<Throwable> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (Throwable cause = failure; cause != null && seen.add(cause) && seen.size() <= 8;
             cause = cause.getCause()) {
            if (!text.isEmpty()) {
                text.append(" <- ");
            }
            text.append(cause.getClass().getName());
            if (cause instanceof FetchFailedException fetcher && fetcher.reason() != null) {
                String reason = fetcher.reason().replaceAll("\\p{Cntrl}", " ").strip();
                text.append(": ").append(reason.length() > most ? reason.substring(0, most) + "..." : reason);
            }
        }
        return text.toString();
    }

    /**
     * The failure of a request dc makes for an {@code oauth} login that was answered with a status that is not tried
     * again: any its {@code accept} does not take but {@code 429} and a {@code 5xx} other than {@code 501}.
     */
    static final class RefusedAnswerException extends ExecutionException {

        @java.io.Serial
        private static final long serialVersionUID = 1L;

        private final int status;

        RefusedAnswerException(int status, String message, Throwable cause) {
            super(message, cause);
            this.status = status;
        }

        /**
         * The status of the answer.
         *
         * @return the status
         */
        int status() {
            return status;
        }
    }

    // whether an answer to a request dc makes for an oauth login is tried again: 429, and a 5xx but 501
    private static boolean triedAgain(int status) {
        return status == TOO_MANY_REQUESTS || status >= 500 && status <= 599 && status != NOT_IMPLEMENTED;
    }

    // ofALogin: the cookies of the login a request of a login is of, or null for a request of a function
    private Fetched send(io.descoped.dc.api.model.api.Request function, String accept, Map<String, Object> variables,
                         Retry retry, boolean toFile, LoginCookies ofALogin) {
        Prepared prepared = null;
        try {
            prepared = prepare(function, accept, variables, ofALogin != null);
            if (shown == null) {
                // the login's cookies go with each hop of the request where their rules and the login allow
                prepared.cookies = ofALogin;
            }
            Logins.Session session = function.login() == null ? null : logins.session(function.login(), this);
            Request request = first(prepared, session);
            return fetch(prepared, request, session, retry, toFile && function.method() == Method.GET
                    ? new TempFileBodyHandler(settings.maxStreamBytes(), Settings.MAX_STREAM_BYTES) : null, null);
        } catch (RuntimeException e) {
            if (function.method() == Method.GET) {
                events.getFailed(prepared == null ? "" : Masking.url(prepared.shown(prepared.url)), e);
            }
            if (prepared != null) {
                // its login may have failed before anything was sent
                prepared.wipe();
            }
            throw e;
        }
    }

    /**
     * The kind of a request function, as its method: {@code Get}, {@code Post}, {@code Put} or {@code Delete}.
     *
     * @param function the function
     * @return the kind
     */
    static String kind(io.descoped.dc.api.model.api.Request function) {
        String method = function.method().name();
        return method.charAt(0) + method.substring(1).toLowerCase(Locale.ROOT);
    }

    /**
     * The request of a function, as it is sent: its method and body, its headers, its URL filled in. A dry run tells
     * it, unsent, with the headers of its login and of its signer masked.
     *
     * @param function  the function
     * @param accept    the {@code Accept} dc sends when the text sets none ({@link AcceptDefaults})
     * @param variables its variables
     * @return the request
     */
    Request request(io.descoped.dc.api.model.api.Request function, String accept, Map<String, Object> variables) {
        Prepared prepared = prepare(function, accept, variables, false);
        return first(prepared, function.login() == null ? null : logins.session(function.login(), this));
    }

    // the request as it is first made, told to a dry run with the signer's headers masked; in a run, the secrets its
    // login's headers read must be bound to its origin
    private Request first(Prepared prepared, Logins.Session session) {
        if (shown == null) {
            if (session != null) {
                requireBound(session.secrets(), prepared.url);
            }
            return prepared.build(session, Map.of());
        }
        Request request = prepared.build(session, prepared.signer == null ? Map.of()
                : credentials.signing().masked(prepared.signer));
        String url = Values.masked(prepared.function.url(), prepared.variables,
                shown.secrets().in(prepared.function.id())::isSecret, "url");
        shown.rehearsal().shown(request, url.startsWith("/") ? shown.source() + url : url,
                prepared.defaults(request));
        return request;
    }

    // the body, the headers and the URL filled in, in that order, and where the credentials may go: a request with a
    // login to an origin the login is not for, with a signer of its own to another origin than the source's, or that
    // reads a secret not bound to its origin, fails before it is sent; a request of a login has its own lines alone
    private Prepared prepare(io.descoped.dc.api.model.api.Request function, String accept, Map<String, Object> variables,
                             boolean ofALogin) {
        return prepare(function, accept, variables, ofALogin, (RequestBodies.Body) null);
    }

    // form: the body of a token request of an oauth login, which dc made itself, else null
    private Prepared prepare(io.descoped.dc.api.model.api.Request function, String accept, Map<String, Object> variables,
                             boolean ofALogin, byte[] form) {
        return prepare(function, accept, variables, ofALogin, form == null ? null : RequestBodies.form(form));
    }

    // given: a body made before, a token request's form or a connector's body, else null
    private Prepared prepare(io.descoped.dc.api.model.api.Request function, String accept, Map<String, Object> variables,
                             boolean ofALogin, RequestBodies.Body given) {
        Read read = new Read();
        RequestBodies.Body body = switch (function.method()) {
            case POST, PUT -> given != null ? given
                    : bodies.body(function.body(), variables, read.body::add);
            case GET, DELETE -> null;
        };
        try {
            return prepare(function, accept, variables, ofALogin, read, body);
        } catch (RuntimeException e) {
            // nothing is sent
            wipe(body, read, ofALogin);
            throw e;
        }
    }

    // the bytes of a body that holds a secret, of a request of a login or one that reads a secret, are wiped once the
    // request is over: java.net.http sends them as they are (RequestBodies.InPlace), and what TLS makes of them is out of
    // dc's reach. A dry run reads no secret, and shows the body it made
    private void wipe(RequestBodies.Body body, Read read, boolean ofALogin) {
        if (body != null && shown == null && (ofALogin || !read.body.isEmpty())) {
            body.wipe();
        }
    }

    private Prepared prepare(io.descoped.dc.api.model.api.Request function, String accept, Map<String, Object> variables,
                             boolean ofALogin, Read read, RequestBodies.Body body) {
        List<Line> own = new ArrayList<>();
        function.headers().forEach((name, written) -> written.forEach(value -> {
            Set<String> lineSecrets = new LinkedHashSet<>();
            String filled = values.fill(value, variables, "headers[" + name + "]", lineSecrets::add);
            own.add(new Line(name, filled, Set.copyOf(lineSecrets)));
        }));
        Values.Filled filled = values.fillStored(function.url(), variables, "url", read.url::add);
        String url = url(filled.text());
        String stored = url(filled.stored());
        Set<String> requestSecrets = read.all(own);
        if (function.login() != null && !credentials.origins().forLogin(function.login(), url)) {
            throw new ExecutionException("The login " + function.login() + " is not for the host of this request");
        }
        if (ofALogin) {
            requireBound(requestSecrets, url);
            return new Prepared(function, accept, variables, body, List.of(), own, url, stored, function.signer(), null,
                    true, read);
        }
        boolean toSource = credentials.origins().toSource(url);
        // the source's headers go to its origin only; without a source, the worker's go with every request; neither
        // goes through another fetcher than http
        List<Map.Entry<String, String>> shared = new ArrayList<>();
        if ((toSource || source == null) && function.fetch() == null) {
            if (!sourceHeaders.isEmpty()) {
                fill(shared, parameters, sourceHeaders, "the source's headers", requestSecrets::add);
            } else {
                workerHeaders.forEach((name, written) -> written.forEach(value -> shared.add(header(name, value))));
            }
        }
        Signer signer = function.signer();
        if (signer != null && !toSource) {
            throw new ExecutionException("The signer " + signer.provider() + "." + signer.name() + " of this request"
                    + " is for the origin of the source's URL, and this request goes to another");
        }
        if (signer == null && toSource) {
            signer = sourceSigner;
        }
        Fetching fetching = fetchWith(function, signer, own, variables, read.options::add);
        requestSecrets.addAll(read.options);
        requireBound(requestSecrets, url);
        return new Prepared(function, accept, variables, body, shared, own, url, stored, signer, fetching, false,
                read);
    }

    /**
     * The secrets each part of a request reads, by name: its body, its URL and the options of its fetcher. A redirect
     * cannot leave them out, so a hop that would carry one to an origin it is not bound to fails.
     */
    private static final class Read {
        private final Set<String> body = new LinkedHashSet<>();
        private final Set<String> url = new LinkedHashSet<>();
        private final Set<String> options = new LinkedHashSet<>();

        // every secret the request reads but the source's headers', so far
        Set<String> all(List<Line> own) {
            Set<String> all = new LinkedHashSet<>(body);
            own.forEach(line -> all.addAll(line.secrets()));
            all.addAll(url);
            return all;
        }
    }

    // whether a header line of the request's own may go to another origin than the request's, where the secrets it
    // read are bound: a line secret by its name never does, nor one secret by what it holds that read no secret (a
    // setting or a call, which no binding of the operator says where it may go)
    private boolean goesElsewhere(Prepared prepared, Line line) {
        if (settings.names().isSecret(line.name())) {
            return false;
        }
        return !prepared.masking.isSecret(line.name()) || !line.secrets().isEmpty();
    }

    /**
     * A header line of a request's own, filled in, and the secrets it read, which go only to the origins they are bound
     * to.
     *
     * @param name    the name
     * @param value   the value
     * @param secrets the names of the secrets it read
     */
    private record Line(String name, String value, Set<String> secrets) {

        Map.Entry<String, String> entry() {
            return header(name, value);
        }

        @Override
        public String toString() {
            return "Line[" + name + "]";
        }
    }

    // in a run, every secret a request reads must be bound to its origin; a dry run sends nothing, and reads no secret
    private void requireBound(Collection<String> secrets, String url) {
        if (shown == null) {
            credentials.secrets().requireBound(secrets, url);
        }
    }

    // the fetch of a request through another fetcher than http, with the values of its options; none in a dry run,
    // which answers with the saved response. A request that a signer would sign, or with a login, fails: a fetcher
    // may make requests of its own, which dc cannot sign
    private Fetching fetchWith(io.descoped.dc.api.model.api.Request function, Signer signer, List<Line> own,
                               Map<String, Object> variables, Consumer<String> read) {
        Fetch fetch = function.fetch();
        if (fetch == null || fetchers == null) {
            return null;
        }
        if (signer != null || function.login() != null) {
            throw new ExecutionException("The request through the fetcher " + fetch.fetcher() + " has a login or a"
                    + " signer, the source's or its own: a fetcher may make requests of its own, which dc cannot"
                    + " sign");
        }
        // a header that is secret by its name, or by what it holds (the run's masking knows both), never goes to a
        // fetcher of a provider: it may send it on to another origin
        for (Line header : own) {
            if (settings.masking().isSecret(header.name())) {
                throw new ExecutionException("The request through the fetcher " + fetch.fetcher() + " has the secret"
                        + " header " + header.name() + ": no secret goes to another fetcher than http");
            }
        }
        Map<String, Object> options = new LinkedHashMap<>();
        fetch.options().forEach((name, option) -> options.put(name, values.argument(option, variables,
                "the fetcher " + fetch.fetcher(), read)));
        return new Fetching(fetch.fetcher(), options);
    }

    /**
     * A request's fetch through another fetcher than {@code http}: the name of the fetcher and the values of its
     * options, which are not shown.
     *
     * @param fetcher the name of the fetcher
     * @param options the values of the options, by name
     */
    private record Fetching(String fetcher, Map<String, Object> options) {
        @Override
        public String toString() {
            return "Fetching[" + fetcher + ", options=" + options.keySet() + "]";
        }
    }

    /**
     * The attempt of a fetcher of a provider, run on a thread of its own. When it is not waited for any more (a timeout,
     * a stop) it is cancelled; what the fetcher still gives after, or gave just as it was abandoned, has its file
     * deleted, by the task when the cancel came first and by {@link #abandon()} when the answer did.
     */
    private static final class FetchTask extends FutureTask<io.descoped.dc.api.fetch.Fetched> {

        FetchTask(java.util.concurrent.Callable<io.descoped.dc.api.fetch.Fetched> fetch) {
            super(fetch);
        }

        @Override
        protected void set(io.descoped.dc.api.fetch.Fetched fetched) {
            super.set(fetched);
            if (isCancelled()) {
                delete(fetched);
            }
        }

        // cancels the attempt; an answer that came before the cancel is not read, and its file is deleted
        void abandon() {
            if (!cancel(true) && state() == State.SUCCESS) {
                delete(resultNow());
            }
        }

        // deletes the file of what a fetcher gave, when it gave one
        static void delete(io.descoped.dc.api.fetch.Fetched fetched) {
            Path given = fetched == null ? null : fetched.file().orElse(null);
            if (given != null) {
                try {
                    Files.deleteIfExists(given);
                } catch (IOException _) {
                    LOG.warn("A file a fetcher gave could not be deleted: {}", given.getFileName());
                }
            }
        }
    }

    // a URL that starts with '/' is relative to the source: the source's URL followed by it
    private String url(String filled) {
        if (!filled.startsWith("/")) {
            return filled;
        }
        if (source == null) {
            throw new IllegalArgumentException("The URL starts with /, which is relative to the source, and the"
                    + " specification has no source");
        }
        return source + filled;
    }

    // the attempts of the request; the file of an item stream is deleted when the request fails; fresh, for a request
    // dc makes for an oauth login, gives its variables and its form anew for each attempt
    private Fetched fetch(Prepared prepared, Request request, Logins.Session session, Retry retry,
                          FileBodyHandler file, Supplier<OAuthAttempt> fresh) {
        return fetch(prepared, request, session, retry, file, fresh, null);
    }

    private Fetched fetch(Prepared prepared, Request request, Logins.Session session, Retry retry,
                          FileBodyHandler file, Supplier<OAuthAttempt> fresh, Refreshing refreshing) {
        io.descoped.dc.api.model.api.Request function = prepared.function;
        Attempts attempts = null;
        long started = System.nanoTime();
        Response response;
        try {
            Acceptance acceptance = new Acceptance(function.accept(), queries, prepared.masking, prepared::shown);
            attempts = new Attempts(prepared, request, session, acceptance, retry, file, fresh, refreshing);
            response = attempts.send();
        } catch (RuntimeException | Error e) {
            Fetched.delete(attempts == null ? file : attempts.file);
            throw e;
        } finally {
            // every attempt is over
            (attempts == null ? prepared : attempts.prepared).wipe();
        }
        long duration = System.nanoTime() - started;
        events.requestDone(kind(function), function.id(), Duration.ofNanos(duration));
        if (response == null) {
            Fetched.delete(attempts.file);
            // the failure of the last attempt is the cause, so the run's failure says why
            throw new IllegalStateException("No response received. An unhandled error occurred: "
                    + Masking.url(prepared.shown(attempts.request.url())), attempts.lastFailure);
        }
        Masking masking = prepared.masking;
        Request sent = attempts.request;
        // the manifest keeps the URL the request asked for, and the URL of the answer and the redirects it followed
        if (response instanceof FetchedResponse fetched) {
            Headers given = masking.headers(fetched.headers());
            String contentType = attempts.contentType != null ? attempts.contentType
                    : given.firstValue("content-type").orElse("application/octet-stream");
            DocumentKind kind = kind(response, attempts.file);
            return new Fetched(response, new FetchInfo(prepared.fetching.fetcher(), List.of(),
                    prepared.stored(sent.url()), prepared.stored(fetched.url()), attempts.hops, fetched.status(),
                    masking.headers(sent.headers().asMap()), given.asMap(), contentType, duration, attempts.details,
                    kind.label()), fetched.url(), new Fetched.Shown(prepared.shown(sent.url()),
                    prepared.shown(fetched.url())), attempts.file, attempts.document(response, kind));
        }
        DocumentKind kind = kind(response, attempts.file);
        FetchInfo info = FetchInfo.http(List.of(), prepared.stored(sent.url()), response.statusCode(),
                masking.headers(sent.headers().asMap()), masking.headers(response.headers().asMap()), duration)
                .ofKind(kind.label());
        String finalUrl = attempts.hops == 0 ? sent.url() : attempts.finalUrl;
        return new Fetched(response, attempts.hops == 0 ? info
                : info.redirected(prepared.stored(attempts.finalUrl), attempts.hops), finalUrl,
                new Fetched.Shown(prepared.shown(sent.url()), prepared.shown(finalUrl)), attempts.file,
                attempts.document(response, kind));
    }

    // the kind of the document of an answer: of its body, or of the first bytes of the file of an item stream
    private static DocumentKind kind(Response response, FileBodyHandler file) {
        byte[] bytes = response.body();
        if (file != null && file.getFile() != null) {
            bytes = firstBytes(file.getFile(), DocumentKind.SNIFFED_BYTES);
        }
        return DocumentKind.of(FetchedResponse.contentType(response), bytes);
    }

    private static byte[] firstBytes(Path file, int most) {
        try (InputStream in = Files.newInputStream(file)) {
            return in.readNBytes(most);
        } catch (IOException _) {
            return new byte[0];
        }
    }

    private static boolean sets(Collection<String> names, String name) {
        return names.stream().anyMatch(name::equalsIgnoreCase);
    }

    private void fill(List<Map.Entry<String, String>> filled, Map<String, Object> variables,
                      Map<String, List<Value>> headers, String field, Consumer<String> read) {
        headers.forEach((name, written) -> written.forEach(value ->
                filled.add(header(name, values.fill(value, variables, field + "[" + name + "]", read)))));
    }

    private static Map.Entry<String, String> header(String name, String value) {
        return new AbstractMap.SimpleImmutableEntry<>(name, value);
    }

    /**
     * A request as one hop sends it: the request's own URL, or a redirect's; its method; whether it carries the
     * source's (or the worker's) headers, the session of its login and its signer's signature; and the request's own
     * header lines that go there. What one hop leaves out, the hops after it leave out too.
     *
     * @param url     the URL, filled in
     * @param method  the method; a {@code post} and a {@code put} carry the request's body
     * @param shared  whether the source's (or the worker's) headers go
     * @param session whether the session of the request's login goes
     * @param signs   whether the request's signer signs it
     * @param own     the request's own header lines that go
     */
    private record Hop(String url, Method method, boolean shared, boolean session, boolean signs, List<Line> own) {

        // whether it carries the request's body
        boolean carriesBody() {
            return method == Method.POST || method == Method.PUT;
        }

        @Override
        public String toString() {
            return "Hop[" + method + " " + Masking.url(url) + "]";
        }
    }

    /**
     * A request of a function made ready: its body, the headers the source gives it (none when it goes to another
     * origin), its own headers, its URL and its signer. A login's headers and a signature are added as it is built.
     */
    private final class Prepared {
        private final io.descoped.dc.api.model.api.Request function;
        // the Accept dc sends when the text sets none
        private final String accept;
        private final Map<String, Object> variables;
        private final RequestBodies.Body body;
        private final List<Map.Entry<String, String>> shared;
        private final List<Line> own;
        private final String url;
        // the URL as the stream keeps it: what a secret wrote in it masked (Values.fillStored)
        private final String storedUrl;
        private final Signer signer;
        // the fetch through another fetcher than http, or null for http
        private final Fetching fetching;
        // whether it is a request of a login, which the size of a block page never reads
        private final boolean ofALogin;
        // the secrets its body, its URL and its fetcher's options read
        private final Read read;
        // the bytes of the body as a signer or a fetcher reads them, read once for every attempt of the request
        private byte[] bodyBytes;
        // the client of its own a request of an oauth login is sent with, or null for the run's
        private Client via;
        // of a request of a login by requests, in a run: the login's cookies so far; else null
        private LoginCookies cookies;
        // of a request of a crawl: how the crawl sends it; else null
        private Crawling crawling;
        // whether a get is sent as a HEAD, each hop too: a connector's HEAD
        private boolean head;
        // its URL as it is shown and stored (shown), made once
        private String shownUrl;
        // of a connector's request: the variables that hold what a setting or a call gave, which are shown masked
        private Set<String> hidden = Set.of();
        // what masks its headers: the run's, and of a connector's request also the headers with such a value
        private Masking masking = settings.masking();

        Prepared(io.descoped.dc.api.model.api.Request function, String accept, Map<String, Object> variables,
                 RequestBodies.Body body, List<Map.Entry<String, String>> shared, List<Line> own, String url,
                 String storedUrl, Signer signer, Fetching fetching, boolean ofALogin, Read read) {
            this.function = function;
            this.accept = accept;
            this.variables = variables;
            this.body = body;
            this.shared = shared;
            this.own = own;
            this.url = url;
            this.storedUrl = storedUrl;
            this.signer = signer;
            this.fetching = fetching;
            this.ofALogin = ofALogin;
            this.read = read;
        }

        /*
         * A URL of the request as a log, a message and the stream are given it: its own URL with what a secret name, a
         * setting or a call wrote in it masked, as a dry run shows it; any other URL of a request whose URL reads
         * such a value (a hop a redirect gave, which may carry it on) as its origin alone. A URL that reads none is
         * given as it is, but for a hop to another origin than the request's (elsewhere). A log or a message masks the
         * query's values on top (Masking.url). The stream keeps less masked: stored.
         */
        String shown(String at) {
            if (shownUrl == null) {
                Masking names = secrets.in(function.id());
                shownUrl = RequestSender.this.url(Values.masked(function.url(), variables,
                        name -> names.isSecret(name) || hidden.contains(name)
                                || variables.get(name) instanceof SecretText, "url"));
            }
            if (at == null) {
                return null;
            }
            if (at.equals(url)) {
                return shownUrl;
            }
            return shownUrl.equals(url) && !elsewhere(at) ? at : Origins.originAlone(at);
        }

        // a URL of the request as the stream keeps it: its own URL with what a secret wrote in it masked, any other URL
        // of a request whose URL reads a secret as its origin alone, and every URL of one that reads none as it is,
        // but for a hop to another origin than the request's (elsewhere)
        String stored(String at) {
            if (at == null) {
                return null;
            }
            if (at.equals(url)) {
                return storedUrl;
            }
            return storedUrl.equals(url) && !elsewhere(at) ? at : Origins.originAlone(at);
        }

        // whether a URL the request ended at is a hop to another origin than the request's, of a request that is not a
        // crawl's: a redirect there (a pre-signed download, its signature in its path or its query, a credential while
        // it lasts) is stored and shown by its origin alone. A crawl's final URL is the document's identity: a crawl
        // follows a redirect only within its scope, and a recrawl reads the final URL back (EarlierCrawl). It compares
        // with the request's own URL, not the hop before: a chain that ends back at the request's origin is kept whole
        private boolean elsewhere(String at) {
            return crawling == null && !Origins.sameOrigin(at, url);
        }

        // the request as it goes to its own URL, with everything it has
        Hop first() {
            return new Hop(url, function.method(), true, true, signer != null, own);
        }

        // the bytes of the body, read once; empty for a request without one
        byte[] bodyBytes() {
            if (bodyBytes == null) {
                bodyBytes = body == null ? new byte[0] : body.read(settings.requestTimeout());
            }
            return bodyBytes;
        }

        // the bytes of the body a hop carries; empty for one that carries none
        byte[] bodyBytes(Hop hop) {
            return hop.carriesBody() ? bodyBytes() : new byte[0];
        }

        // wipes the body, and the bytes read of it for a signer or a fetcher (which keep copies of their own), when it
        // holds a secret: the request is over
        void wipe() {
            RequestSender.this.wipe(body, read, ofALogin);
            if (bodyBytes != null && shown == null && (ofALogin || !read.body.isEmpty())) {
                Arrays.fill(bodyBytes, (byte) 0);
            }
        }

        // the headers in the order a hop sends them, without a signature: the body's Content-Type, the source's, the
        // login's, the request's own, the cookies of the login a request of a login is of, then dc's defaults (not in
        // a dry run, which shows the headers the text gives)
        List<Map.Entry<String, String>> headers(Hop hop, Logins.Session session) {
            return headers(hop, session, Set.of());
        }

        // the same, without a default of a name the signature gives
        private List<Map.Entry<String, String>> headers(Hop hop, Logins.Session session, Set<String> signed) {
            List<Map.Entry<String, String>> headers = new ArrayList<>();
            if (hop.carriesBody() && body != null && body.contentType() != null) {
                headers.add(header(CONTENT_TYPE, body.contentType()));
            }
            if (hop.shared()) {
                headers.addAll(shared);
            }
            if (session != null && hop.session()) {
                session.headers().forEach((name, written) -> written.forEach(value -> headers.add(header(name,
                        value))));
                String cookie = session.cookie(hop.url());
                if (cookie != null) {
                    headers.add(header(COOKIE, cookie));
                }
            }
            hop.own().forEach(line -> headers.add(line.entry()));
            if (crawling != null && crawling.conditions() != null
                    && crawling.conditions().url().equals(CanonicalUrl.of(hop.url()))) {
                crawling.conditions().headers().forEach((name, value) -> headers.add(header(name, value)));
            }
            if (cookies != null) {
                String cookie = cookies.header(hop.url(), Instant.now());
                if (cookie != null) {
                    headers.add(header(COOKIE, cookie));
                }
            }
            if (shown == null) {
                List<String> given = new ArrayList<>(signed);
                headers.forEach(header -> given.add(header.getKey()));
                defaults(given).forEach((name, value) -> headers.add(header(name, value)));
            }
            return headers;
        }

        // the headers dc adds to a request that has headers of these names, by name
        private Map<String, String> defaults(Collection<String> given) {
            Map<String, String> added = new LinkedHashMap<>();
            if (!sets(given, USER_AGENT)) {
                added.put(USER_AGENT, settings.headers().userAgent());
            }
            if (!sets(given, ACCEPT)) {
                added.put(ACCEPT, accept);
            }
            // dc decodes what its own http reads; a fetcher of a provider negotiates its own coding
            if (function.fetch() == null && !sets(given, ACCEPT_ENCODING)) {
                added.put(ACCEPT_ENCODING, DecodingBodyHandler.ACCEPT_ENCODING);
            }
            if (settings.headers().acceptLanguage() != null && !sets(given, ACCEPT_LANGUAGE)) {
                added.put(ACCEPT_LANGUAGE, settings.headers().acceptLanguage());
            }
            return added;
        }

        // what dc would add to a request a dry run tells, which has the text's headers alone
        Map<String, String> defaults(Request request) {
            return defaults(request.headers().asMap().keySet());
        }

        // whether the text gives a hop an Accept: a line of the source, of its login or of the request's own
        boolean writesAccept(Hop hop, Logins.Session session) {
            return hop.shared() && shared.stream().anyMatch(header -> ACCEPT.equalsIgnoreCase(header.getKey()))
                    || session != null && sets(session.headers().keySet(), ACCEPT)
                    || hop.own().stream().anyMatch(line -> ACCEPT.equalsIgnoreCase(line.name()));
        }

        // the request to its own URL with the headers of a session of its login, or without, and the signature last
        Request build(Logins.Session session, Map<String, String> signature) {
            return build(first(), session, signature);
        }

        // the request of a hop with the headers of a session of its login, or without, and the signature last; a get
        // of a crawl that asks before it renders is a HEAD
        Request build(Hop hop, Logins.Session session, Map<String, String> signature) {
            Request.Builder builder = Request.newRequestBuilder();
            switch (hop.method()) {
                case GET -> {
                    if (head || crawling != null && crawling.head()) {
                        builder.HEAD();
                    } else {
                        builder.GET();
                    }
                }
                case POST -> builder.POST(body.publisher());
                case PUT -> builder.PUT(body.publisher());
                case DELETE -> builder.DELETE();
            }
            headers(hop, session, signature.keySet())
                    .forEach(header -> builder.header(header.getKey(), header.getValue()));
            signature.forEach(builder::header);
            builder.url(hop.url());
            return builder.build();
        }

        // the headers that sign a hop of the request as it will be sent with the session
        Map<String, String> sign(Hop hop, Logins.Session session, Request request) {
            Map<String, List<String>> headers = new LinkedHashMap<>();
            headers(hop, session).forEach(header -> headers.computeIfAbsent(header.getKey(), _ -> new ArrayList<>())
                    .add(header.getValue()));
            // a secret an argument of the signer reads, and a key it signs with, must be bound to the request's origin,
            // checked before it is read
            return credentials.signing().sign(signer, variables, new SignedRequest(hop.method().name(),
                    URI.create(request.url()), headers, bodyBytes(hop)), secret -> requireBound(List.of(secret),
                    hop.url()), key -> credentials.secrets().requireSigns(key, hop.url()));
        }
    }

    // the attempts of one request
    private final class Attempts {
        private Prepared prepared;
        private final io.descoped.dc.api.model.api.Request function;
        private final Acceptance acceptance;
        private Map<String, Object> variables;
        private final Retry retry;
        // of a request dc makes for an oauth login: its variables and form, made new for each attempt; else null
        private final Supplier<OAuthAttempt> fresh;
        // of a token request of the refresh token grant: its secret and the lock of its renewal; else null
        private final Refreshing refreshing;
        // the status of the answer to the attempt sent last, or -1 when it has none
        private int answered = -1;
        // the request as last sent, and the session of its login it was sent with
        private Request request;
        private Logins.Session session;
        // the names of the headers the signature of the exchange sent last gave
        private Set<String> signedNames = Set.of();
        private boolean renewed;
        // whether a resource's DPoP nonce was asked for and given: once a request
        private boolean nonceGiven;
        // a second 401, or a login that failed: no attempt is tried again
        private boolean noMoreAttempts;
        private FileBodyHandler file;
        private Exception lastFailure;
        // the attempt sent last, from 1, and whether another may follow it
        private int attempt;
        private boolean moreAttempts;
        // the wait a busy source asks for before the next attempt, or null for the nap
        private Duration busy;
        // of the last answer of a fetcher of a provider: whether it had no status, its content type and its details
        private boolean statusless;
        private String contentType;
        private Map<String, String> details = Map.of();
        // the place of the attempt sent last, which the host's retry budget reads
        private RunLimits.Pass lastPass;
        // of the attempt sent last: the URL its answer came from, the redirects it followed to it, and whether the
        // request that got that answer carried the login's session
        private String finalUrl;
        private int hops;
        private boolean sessionSent;
        // the document of the answer a cost line read last, and that answer
        private Doc read;
        private Response readOf;

        Attempts(Prepared prepared, Request request, Logins.Session session, Acceptance acceptance, Retry retry,
                 FileBodyHandler file, Supplier<OAuthAttempt> fresh, Refreshing refreshing) {
            this.prepared = prepared;
            this.function = prepared.function;
            this.request = request;
            this.session = session;
            this.acceptance = acceptance;
            this.variables = prepared.variables;
            this.retry = retry;
            this.file = file;
            this.fresh = fresh;
            this.refreshing = refreshing;
        }

        // null when every attempt failed; lastFailure then holds the last failure
        Response send() {
            int count = fresh == null ? settings.retryCount() : OAUTH_ATTEMPTS;
            for (attempt = 1; attempt <= count; attempt++) {
                moreAttempts = attempt < count;
                busy = null;
                answered = -1;
                try {
                    if (fresh != null && attempt > 1) {
                        // a request dc makes for an oauth login is made anew: a grant is never sent twice
                        Client via = prepared.via;
                        prepared.wipe();
                        OAuthAttempt next = fresh.get();
                        prepared = prepare(function, prepared.accept, next.variables(), true, next.form());
                        prepared.via = via;
                        variables = prepared.variables;
                        request = prepared.build(null, Map.of());
                    }
                    return retry == null ? attempt(true) : whileTheRuleMatches();
                } catch (RuntimeException e) {
                    // an interrupted thread (the run is stopped or failed) does not try again, nor a request its
                    // login could not make good, nor one a busy source asks to wait too long for
                    if (Thread.currentThread().isInterrupted() || noMoreAttempts) {
                        throw e;
                    }
                    if (refreshing != null && answered != TOO_MANY_REQUESTS && answered != UNAVAILABLE) {
                        // the issuer may have taken the refresh token: never sent again
                        throw mayHaveBeenUsed(e);
                    }
                    lastFailure = e;
                    if (attempt < count && lastPass != null && !limits.retry(lastPass)) {
                        events.attemptFailed(kind(function), function.id(), attempt);
                        throw new IllegalStateException("No response received. The retry budget of the host is spent,"
                                + " or it blocked dc, so the request is not tried again: " + Masking.url(prepared.shown(request.url())),
                                e);
                    }
                    failed(attempt, count);
                    if (fresh != null && busy == null && attempt < count) {
                        // dc's own request for an oauth login backs off after a failure without an answer too
                        busy = backoff();
                    }
                    if (LOG.isErrorEnabled()) {
                        LOG.error("Request error occurred - retrying {} of {}: {} ({})", attempt, count,
                                Masking.url(prepared.shown(request.url())), failure(e));
                    }
                    // a busy source's wait is set only when another attempt follows; the nap follows every failure
                    if (busy != null) {
                        sleep(busy);
                    } else {
                        nap();
                    }
                }
            }
            return null;
        }

        // a token request of the refresh token grant that failed without an answer a server gives before it processes
        // a request: it fails, and names the secret only
        private ExecutionException mayHaveBeenUsed(Exception cause) {
            noMoreAttempts = true;
            return new ExecutionException("The token request got "
                    + (answered < 0 ? "no answer (" + cause.getClass().getSimpleName() + ")" : "the answer " + answered)
                    + ", and the issuer may have used " + refreshing.used() + ": it is not sent again. When the issuer"
                    + " rotated a refresh token, the secret holds a used one");
        }

        // whether a request dc makes for an oauth login is tried again after an answer: a refresh grant only after a
        // 429 or a 503, any other after a 429 and a 5xx but 501
        private boolean triedAgainAfter(int status) {
            return refreshing != null ? status == TOO_MANY_REQUESTS || status == UNAVAILABLE : triedAgain(status);
        }

        // checks an answer; a 429 or a 503 the request does not take sets the wait before the next attempt first
        private void check(Response response) {
            if (statusless) {
                return;
            }
            int status = response.statusCode();
            answered = status;
            if (refreshing != null && status >= 500 && !triedAgainAfter(status) && !acceptance.takes(status)) {
                throw mayHaveBeenUsed(new IllegalStateException(String.valueOf(status)));
            }
            if (fresh != null && !acceptance.takes(status) && !triedAgainAfter(status)) {
                noMoreAttempts = true;
                RuntimeException refusal = null;
                try {
                    acceptance.check(request, response, finalUrl, variables);
                } catch (RuntimeException e) {
                    refusal = e;
                }
                throw new RefusedAnswerException(status, "The answer has the status " + status + ", which is not"
                        + " tried again: " + Masking.url(prepared.shown(request.url())), refusal);
            }
            if (moreAttempts && (isBusy(status) || fresh != null && triedAgainAfter(status)) && !acceptance.takes(status)
                    && (retry == null || retry.status() != status)) {
                busy = busyWait(response, status);
            }
            acceptance.check(request, response, finalUrl, variables);
        }

        // 429, 503, or a status the text says its host answers to say it is busy (busy when status)
        private boolean isBusy(int status) {
            return status == TOO_MANY_REQUESTS || status == UNAVAILABLE
                    || limits.signals(finalUrl).busy().contains(status);
        }

        // with Retry-After, none here: the host is paused until then, and the next attempt waits for it at the limiter;
        // a Retry-After longer than the bound fails the request. Without one, the back-off of the attempt
        private Duration busyWait(Response response, int status) {
            Duration told = RetryAfter.of(response.headers().asMap(), Instant.now());
            if (refreshing != null && told != null && told.compareTo(Renewals.LONGEST_WAIT) > 0) {
                noMoreAttempts = true;
                throw new ExecutionException("The token endpoint answered " + status + " and asks, with Retry-After,"
                        + " for a longer wait than a renewal of " + refreshing.used() + " may"
                        + " wait (" + Renewals.LONGEST_WAIT.toSeconds() + " seconds), so the login fails");
            }
            if (told != null && told.compareTo(settings.retryAfterMax()) > 0 && limits.budgeted(finalUrl)) {
                // the source's word that its quota is spent: the host's budget is held until then, and the next
                // attempt waits for it at the limiter, within data.collector.limits.budget-wait
                if (LOG.isInfoEnabled()) {
                    LOG.info("The source answered {} with a Retry-After past the longest pause: its budget is held"
                            + " until then: {}", status, Masking.url(prepared.shown(request.url())));
                }
                return Duration.ZERO;
            }
            if (told != null && told.compareTo(settings.retryAfterMax()) > 0) {
                noMoreAttempts = true;
                throw waitTooLong(response, status);
            }
            Duration wait = told != null ? Duration.ZERO : backoff();
            if (LOG.isInfoEnabled()) {
                LOG.info("The source answered {}{}; attempt {} is sent {}: {}", status,
                        told != null ? " with Retry-After" : "", attempt + 1,
                        told != null ? "when the host's pause ends" : "in " + wait.toMillis() + " ms",
                        Masking.url(prepared.shown(request.url())));
            }
            return wait;
        }

        // the failure of a request whose source asks for a longer wait than the longest: with the refusal the text's
        // own rule for the answer gives, when it gives one
        private IllegalStateException waitTooLong(Response response, int status) {
            RuntimeException refusal = null;
            try {
                acceptance.check(request, response, finalUrl, variables);
            } catch (RuntimeException e) {
                refusal = e;
            }
            return new IllegalStateException("The source answered " + status + " and asks, with Retry-After,"
                    + " for a longer wait than data.collector.http.retry-after.max allows, so the request is"
                    + " not sent again: " + Masking.url(prepared.shown(request.url())), refusal);
        }

        // the first wait, doubled for each attempt before this one, at most the longest; then between none and all of
        // it (full jitter), so the requests a busy source refused at once do not come back at once
        private Duration backoff() {
            Duration wait = settings.backoffFirst();
            for (int doubled = 1; doubled < attempt && wait.compareTo(settings.backoffMax()) < 0; doubled++) {
                wait = wait.multipliedBy(2);
            }
            Duration longest = refreshing != null && settings.backoffMax().compareTo(Renewals.LONGEST_WAIT) > 0
                    ? Renewals.LONGEST_WAIT : settings.backoffMax();
            long nanos = (wait.compareTo(longest) > 0 ? longest : wait).toNanos();
            return Duration.ofNanos(ThreadLocalRandom.current().nextLong(nanos + 1));
        }

        // tells that an attempt failed, and that it is tried again when attempts are left
        private void failed(int attempt, int count) {
            events.attemptFailed(kind(function), function.id(), attempt);
            if (attempt < count) {
                events.requestRetried(Masking.url(prepared.shown(request.url())), attempt);
            }
        }

        // sent again after the rule's wait while the answer has the rule's status; then checked
        private Response whileTheRuleMatches() {
            Response response = attempt(false);
            while (!statusless && response.statusCode() == retry.status()) {
                if (LOG.isInfoEnabled()) {
                    LOG.info("Retry in {} cause {} @ {}", retry.every(), Masking.body(response.body(), response.headers()),
                            Masking.url(prepared.shown(request.url())));
                }
                sleep(retry.every());
                response = attempt(false);
            }
            check(response);
            return response;
        }

        // an answer, sent again once with the login renewed when it is a 401 the request does not take; sent again
        // once with a new proof when a resource asks for its DPoP nonce; checked
        private Response attempt(boolean check) {
            Response response = answer();
            if (asksForNonce(response)) {
                nonceGiven = true;
                if (LOG.isInfoEnabled()) {
                    LOG.info("The source asks the login '{}' for its DPoP nonce: sent again once with it: {}",
                            function.login(), Masking.url(prepared.shown(request.url())));
                }
                return attempt(check);
            }
            if (isUnauthorized(response)) {
                if (renewed) {
                    noMoreAttempts = true;
                    check(response);
                    // a crawl takes the second 401 as its answer
                    return response;
                }
                renewed = true;
                if (LOG.isInfoEnabled()) {
                    LOG.info("The login '{}' runs again after a 401 from {}", function.login(),
                            Masking.url(prepared.shown(request.url())));
                }
                try {
                    session = logins.renew(function.login(), session, RequestSender.this);
                    requireBound(session.secrets(), prepared.url);
                } catch (RuntimeException e) {
                    noMoreAttempts = true;
                    throw e;
                }
                request = prepared.build(session, Map.of());
                return attempt(check);
            }
            if (check) {
                check(response);
            }
            return response;
        }

        // a 401 of a resource that asks for a DPoP nonce (RFC 9449 9: WWW-Authenticate with use_dpop_nonce, and the
        // nonce), the first time; its nonce is kept, and the next proof carries it
        private boolean asksForNonce(Response response) {
            if (statusless || nonceGiven || shown != null || !sessionSent || session.dpop() == null
                    || response.statusCode() != UNAUTHORIZED) {
                return false;
            }
            String nonce = null;
            boolean asks = false;
            for (Map.Entry<String, List<String>> header : response.headers().asMap().entrySet()) {
                if (Dpop.NONCE_HEADER.equalsIgnoreCase(header.getKey()) && !header.getValue().isEmpty()) {
                    nonce = header.getValue().getFirst();
                } else if (WWW_AUTHENTICATE.equalsIgnoreCase(header.getKey())) {
                    asks |= header.getValue().stream().anyMatch(value -> value.contains("use_dpop_nonce"));
                }
            }
            return asks && session.dpop().nonce(finalUrl, nonce);
        }

        // a 401 to a request with a login, which neither its accept nor its retry takes, in a run
        private boolean isUnauthorized(Response response) {
            return !statusless && response.statusCode() == UNAUTHORIZED && sessionSent && logins.renews()
                    && (prepared.crawling != null || !acceptance.takes(UNAUTHORIZED))
                    && (retry == null || retry.status() != UNAUTHORIZED);
        }

        // the answer of an attempt: of the request's own URL, or, when that is a redirect dc follows, of the last hop
        // of its redirects (RFC 9110 15.4). Each hop is an exchange of its own, at the gate of its host; a redirect
        // dc does not follow (a loop, one past the most, from https to http, one a dry run meets) fails the request
        private Response answer() {
            Hop hop = prepared.first();
            hops = 0;
            Response response = exchange(hop, true);
            Set<String> seen = new HashSet<>();
            seen.add(seen(hop));
            String location;
            while ((location = location(response)) != null) {
                URI target = target(hop, location);
                String from = origin(hop.url());
                String to = origin(target.toString());
                requireFollowable(hop, target, from, to);
                if (prepared.cookies != null) {
                    // a login by requests keeps the cookies each hop of its request is given
                    prepared.cookies.take(hop.url(), values(response, "set-cookie"), Instant.now());
                }
                Hop next = next(hop, response.statusCode(), target.toString());
                if (!seen.add(seen(next))) {
                    throw refusedRedirect("redirect.loop", "The redirect from " + from + " to " + to + " leads back"
                            + " to a URL the request was sent to before");
                }
                hops++;
                if (LOG.isDebugEnabled()) {
                    LOG.debug("A redirect {} from {} to {} is followed, hop {}", response.statusCode(), from, to,
                            hops);
                }
                response = exchange(next, false);
                hop = next;
            }
            return response;
        }

        // a redirect dc does not follow fails the request, the first rule it breaks naming it: a dry run's, one more than
        // the most hops, from https to http, and one a crawl's scope or robots.txt does not allow
        private void requireFollowable(Hop hop, URI target, String from, String to) {
            if (shown != null) {
                // a dry run sends nothing, and follows nothing: the redirect is told
                shown.rehearsal().redirected(to);
                throw refusedRedirect("redirect.dry-run", "The saved response is a redirect from " + from
                        + " to " + to + ", which a dry run does not follow");
            }
            if (hops >= redirects()) {
                throw refusedRedirect("redirect.too-many", "The redirect from " + from + " to " + to + " is one"
                        + " more than the " + redirects() + " a request follows"
                        + " (data.collector.http.redirects.max)");
            }
            if ("https".equalsIgnoreCase(URI.create(hop.url()).getScheme())
                    && "http".equalsIgnoreCase(target.getScheme())) {
                throw refusedRedirect("redirect.https-to-http", "The redirect from " + from + " to " + to
                        + " leaves https for http, which dc never follows");
            }
            String refused = prepared.crawling == null ? null : prepared.crawling.hop().apply(target.toString());
            if (refused != null) {
                throw refusedRedirect(refused, "The redirect from " + from + " to " + to + (DISALLOWED.equals(
                        refused) ? " goes where robots.txt disallows the crawl" : " leaves what the crawl fetches"));
            }
        }

        // the most hops the request follows: a crawl's own, or the configuration's
        private int redirects() {
            return prepared.crawling != null ? Math.max(prepared.crawling.redirects(), settings.redirects())
                    : settings.redirects();
        }

        // the Location of an answer that is a redirect dc follows: 301, 302, 303, 307 or 308, with a Location, which
        // neither the request's accept nor its retry while takes; null for any other answer, for every answer of a
        // request dc makes for an oauth login, and when no redirect is followed (data.collector.http.redirects.max 0)
        private String location(Response response) {
            if (statusless || fresh != null || redirects() == 0) {
                return null;
            }
            int status = response.statusCode();
            if (!REDIRECTS.contains(status) || prepared.crawling == null && acceptance.takes(status)
                    || retry != null && retry.status() == status) {
                return null;
            }
            List<String> location = values(response, "location");
            return location.isEmpty() || location.getFirst().isBlank() ? null : location.getFirst().strip();
        }

        // the URL a Location leads to, resolved against the URL of the hop it answered, without a fragment; one that
        // is not an http or https URL with a host fails the request
        private URI target(Hop hop, String location) {
            URI base = URI.create(hop.url());
            URI target;
            try {
                URI reference = new URI(location);
                // a base without a path resolves as if its path were /
                if (base.getRawPath() == null || base.getRawPath().isEmpty()) {
                    base = new URI(base.getScheme(), base.getRawAuthority(), "/", null, null);
                }
                target = base.resolve(reference);
                target = new URI(target.getScheme(), target.getRawAuthority(), target.getRawPath(),
                        target.getRawQuery(), null);
                target = URI.create(target.toString());
            } catch (URISyntaxException | IllegalArgumentException _) {
                throw refusedRedirect("redirect.bad-location", "The redirect from " + origin(hop.url()) + " has a"
                        + " Location that is not a URL");
            }
            if (target.getHost() == null || !("http".equalsIgnoreCase(target.getScheme())
                    || "https".equalsIgnoreCase(target.getScheme()))) {
                throw refusedRedirect("redirect.bad-location", "The redirect from " + origin(hop.url()) + " has a"
                        + " Location that is not an http or https URL with a host");
            }
            return target;
        }

        // the next hop: 303, and 301 or 302 after a post, become a get without the body; 307 and 308 keep the method
        // and the body. It carries what the hop before it carried that may go to its origin: the source's (or the
        // worker's) headers and the signer only to the request's own origin, the login's session to its origins, a
        // header line of the request's own that is secret by its name only to the request's origin, and one that reads
        // a secret only to an origin the secret is bound to. What is left out is logged by name. A body or a URL that
        // reads a secret the origin is not bound to cannot be left out: the request fails before the hop is sent
        private Hop next(Hop from, int status, String url) {
            Method method = from.method();
            if (status == SEE_OTHER && method != Method.GET || (status == MOVED || status == FOUND)
                    && method == Method.POST) {
                method = Method.GET;
            }
            boolean sameOrigin = Origins.sameOrigin(url, prepared.url);
            boolean shared = from.shared() && sameOrigin;
            boolean signs = from.signs() && sameOrigin;
            boolean withSession = from.session() && session != null && credentials.origins()
                    .forLogin(function.login(), url) && credentials.secrets().mayGo(session.secrets(), url);
            List<Line> own = new ArrayList<>();
            List<String> leftOut = new ArrayList<>();
            for (Line line : from.own()) {
                if ((sameOrigin || goesElsewhere(prepared, line))
                        && credentials.secrets().mayGo(line.secrets(), url)) {
                    own.add(line);
                } else {
                    leftOut.add("the header " + line.name());
                }
            }
            if (from.shared() && !shared && !prepared.shared.isEmpty()) {
                leftOut.add(0, (sourceHeaders.isEmpty() ? "the worker's headers " : "the source's headers ")
                        + prepared.shared.stream().map(Map.Entry::getKey).distinct().toList());
            }
            if (from.session() && session != null && !withSession) {
                leftOut.add("the login " + function.login());
            }
            if (from.signs() && !signs) {
                leftOut.add("the signer " + prepared.signer.provider() + "." + prepared.signer.name());
            }
            Hop next = new Hop(url, method, shared, withSession, signs, List.copyOf(own));
            String to = origin(url);
            if (next.carriesBody() && !credentials.secrets().mayGo(prepared.read.body, url)) {
                throw refusedRedirect(REDIRECT_SECRET, "The redirect " + status + " to " + to + " keeps the body,"
                        + " which reads a secret that may not go there");
            }
            if (!prepared.read.url.isEmpty() && target(url).equals(target(prepared.url))
                    && !credentials.secrets().mayGo(prepared.read.url, url)) {
                throw refusedRedirect(REDIRECT_SECRET, "The redirect to " + to + " repeats the request's path and"
                        + " query, which read a secret that may not go there");
            }
            if (prepared.fetching != null && !credentials.secrets().mayGo(prepared.read.options, url)) {
                throw refusedRedirect(REDIRECT_SECRET, "The redirect to " + to + " is fetched with the options of"
                        + " the fetcher " + prepared.fetching.fetcher() + ", which read a secret that may not go"
                        + " there");
            }
            if (!leftOut.isEmpty() && LOG.isInfoEnabled()) {
                LOG.info("The redirect to {} leaves out what may not go there: {}", to, String.join(", ", leftOut));
            }
            return next;
        }

        // the failure of a request whose redirect dc does not follow; no attempt follows it
        private ExecutionException refusedRedirect(String code, String message) {
            noMoreAttempts = true;
            return new ExecutionException(code + ": " + message);
        }

        // what makes a hop the same as one before it: its method and its URL, its scheme and host in lower case and
        // a default port left out
        private static String seen(Hop hop) {
            return hop.method() + " " + origin(hop.url()) + target(hop.url());
        }

        // the origin of a URL, as a message names it
        private static String origin(String url) {
            io.descoped.dc.api.plan.Origin origin = io.descoped.dc.api.plan.Origin.of(url);
            return origin == null ? "a URL with no origin" : origin.toString();
        }

        // the path and query of a URL, the path / when it has none
        private static String target(String url) {
            URI uri = URI.create(url);
            String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
            return path + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
        }

        // the values of a header of an answer, whatever the case of its name
        private static List<String> values(Response response, String name) {
            return response.headers().asMap().entrySet().stream()
                    .filter(header -> name.equalsIgnoreCase(header.getKey()))
                    .flatMap(header -> header.getValue().stream()).toList();
        }

        // one exchange of a hop: its address checked, a place at the gate of its host, the request signed for it,
        // sent, and its answer, or the failure of the fetch, told to the limiter as the place is given back; an
        // exchange given up by an interrupt, or whose signer failed, tells nothing. The failure of
        // the exchange is the first one seen: the client's, as it completed the answer, or else the wait's. A signer
        // signs each hop once it has its place, so that a signature made with the time is fresh
        private Response exchange(Hop hop, boolean first) {
            if (shown == null) {
                // before a place is taken: a host dc must not reach joins no gate
                guarded(hop);
            }
            RunLimits.Pass pass;
            try {
                // costed by the method it is sent with: a crawl's question before it renders is a HEAD
                boolean head = hop.method() == Method.GET && (prepared.head
                        || prepared.crawling != null && prepared.crawling.head());
                pass = limits.enter(hop.url(), head ? "HEAD" : hop.method().name());
                lastPass = pass;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ExecutionException(e);
            } catch (HostBlockedException e) {
                noMoreAttempts = true;
                throw e;
            }
            try (pass) {
                if (refreshing != null && refreshing.lock() != null) {
                    requireLock();
                }
                boolean withSession = session != null && hop.session();
                Request sending = request;
                if (!first) {
                    sending = prepared.build(hop, withSession ? session : null, Map.of());
                }
                signedNames = Set.of();
                if (shown == null && (hop.signs() || withSession && session.dpop() != null)) {
                    sending = signed(hop, sending, withSession);
                    if (first) {
                        request = sending;
                    }
                }
                Response response;
                try {
                    response = answerInPlace(sending, hop);
                } catch (RuntimeException e) {
                    if (!Thread.currentThread().isInterrupted()) {
                        pass.answered(Outcomes.ofFailure(e));
                    }
                    throw e;
                }
                finalUrl = hop.url();
                sessionSent = withSession;
                if (shown != null) {
                    // a dry run's saved response is no host's word on dc
                    return response;
                }
                if (!statusless && withSession && session.dpop() != null) {
                    // a resource server may give a new DPoP nonce with any answer (RFC 9449 9)
                    response.headers().asMap().forEach((name, given) -> {
                        if (Dpop.NONCE_HEADER.equalsIgnoreCase(name) && !given.isEmpty()) {
                            session.dpop().nonce(hop.url(), given.getFirst());
                        }
                    });
                }
                Answer answer = outcome(response, sending, hop);
                pass.answered(answer);
                readBudgets(pass, response);
                if (answer.outcome() == Outcome.BLOCKED) {
                    // a block page is not the source's content: the request fails, and is not tried again
                    noMoreAttempts = true;
                    throw new HostBlockedException(RunLimits.host(hop.url()), answer.why(), false, null);
                }
                return response;
            }
        }

        // what an answer says of its host's budgets: what its cost line reads of a 2xx answer, and the source's word on
        // each budget the text declares. A login's answer is never read, and what cannot be read adds nothing: reading
        // a cost never fails a request
        private void readBudgets(RunLimits.Pass pass, Response response) {
            Cost line = pass.cost();
            boolean reads = line != null && line.reading() != null;
            if (prepared.ofALogin || statusless || !reads && pass.budgets().isEmpty()) {
                return;
            }
            Map<String, List<String>> headers = response.headers().asMap();
            long added = 0;
            int status = response.statusCode();
            if (reads && status >= 200 && status < 300) {
                try {
                    added = added(line, response, headers);
                } catch (RuntimeException e) {
                    LOG.debug("The cost of an answer could not be read ({}): it adds nothing",
                            e.getClass().getSimpleName());
                }
            }
            pass.read(added, budgetWords(pass, headers));
        }

        // what the headers of an answer say of each budget: the units it has left, and when it renews
        private static List<RunLimits.BudgetWord> budgetWords(RunLimits.Pass pass, Map<String, List<String>> headers) {
            Instant now = pass.now();
            List<RunLimits.BudgetWord> words = new ArrayList<>();
            for (UnitBudget budget : pass.budgets()) {
                Long left = budget.left() == null ? null : BudgetHeaders.number(headers, budget.left());
                Instant renews = budget.renews() == null ? null : BudgetHeaders.renews(headers, budget.renews(), now);
                if (left != null || renews != null) {
                    words.add(new RunLimits.BudgetWord(budget, left, renews));
                }
            }
            return words;
        }

        // the units an answer adds to the cost of its attempt: so many for each item, or the whole number it gives,
        // less the cost spent before it was sent
        private long added(Cost line, Response response, Map<String, List<String>> headers) {
            return switch (line.reading()) {
                case Cost.PerItem(var units, var split) -> (long) units * queries.items(split, document(response),
                        Map.of()).size();
                case Cost.Told(Cost.HeaderNumber(var header)) -> {
                    Long told = BudgetHeaders.number(headers, HeaderRead.of(header));
                    yield told == null ? 0 : told - line.units();
                }
                case Cost.Told(Cost.BodyNumber(var query)) -> {
                    Doc document = document(response);
                    Object told = queries.value(query, document, document, Map.of());
                    long units = switch (told) {
                        case Number number -> number.longValue();
                        case String text -> Long.parseLong(text.strip());
                        case null, default -> line.units();
                    };
                    yield units < 0 ? 0 : units - line.units();
                }
            };
        }

        // the document of the request's answer for its steps: the one a cost line read of it, when one did and it is of
        // the same kind (not an item stream's file)
        Doc document(Response response, DocumentKind kind) {
            if (readOf == response && read != null && file == null && read.kind() == kind) {
                return read;
            }
            return Doc.response(response.body(), kind);
        }

        // the document of an answer a cost line reads, made once: the step reads the same one when the answer is the
        // request's
        private Doc document(Response response) {
            if (readOf != response) {
                byte[] body = response.body() == null ? new byte[0] : response.body();
                read = Doc.response(body, DocumentKind.of(FetchedResponse.contentType(response), body));
                readOf = response;
            }
            return read;
        }

        // the address of each hop checked before it is sent, the first included: a host the text names is the
        // author's, and only a metadata address is refused there (by its name and literal alone when a fetcher of a
        // plug-in fetches it); a host a value, a setting or a call fills in, or a redirect leads to, is refused on any
        // address dc must not reach. A refused address fails the request; a name that cannot be resolved fails the
        // attempt
        private void guarded(Hop hop) {
            boolean named = credentials.origins().named(hop.url());
            try {
                if (named && prepared.fetching != null) {
                    // a fetcher of a plug-in connects on its own: a name the text gives is not resolved for it
                    guard.checkName(hop.url());
                } else {
                    guard.check(hop.url(), named);
                }
            } catch (AddressGuard.AddressRefusedException e) {
                if (e.refused()) {
                    noMoreAttempts = true;
                }
                throw e;
            }
        }

        // the answer as the limiter reads it: its status, headers, content type and first bytes, and what the request
        // accepts, with the signals of the host it came from. The Accept dc added is not read: it is no word of the
        // text about what the source must answer
        private Answer outcome(Response response, Request sent, Hop hop) {
            OptionalInt status = statusless ? OptionalInt.empty() : OptionalInt.of(response.statusCode());
            String type = contentType != null ? contentType
                    : response.headers().firstValue(CONTENT_TYPE).orElse(null);
            List<String> accepts = sent.headers().asMap().entrySet().stream()
                    .filter(header -> ACCEPT.equalsIgnoreCase(header.getKey()))
                    .flatMap(header -> header.getValue().stream()).toList();
            // dc adds its Accept only when neither a line of the text nor the signature gives one
            if (!prepared.writesAccept(hop, sessionSent ? session : null) && !sets(signedNames, ACCEPT)) {
                accepts = List.of();
            }
            // a 401 that renews the login is its expiry; one after the login was renewed ends the request: a refusal
            boolean renews = !statusless && isUnauthorized(response) && !renewed;
            Signals signals = limits.signals(hop.url());
            boolean unsized = prepared.ofALogin || prepared.crawling != null && !prepared.crawling.sized();
            return Outcomes.of(status, response.headers().asMap(), type, firstBytes(response), size(response),
                    accepts, renews, unsized ? signals.ofALogin() : signals, Instant.now());
        }

        // the size of an answer's body: of its body, or of the file of an item stream it was written to
        private long size(Response response) {
            byte[] body = response.body();
            if (body != null && body.length > 0) {
                return body.length;
            }
            if (file == null || file.getFile() == null) {
                return 0;
            }
            try {
                return Files.size(file.getFile());
            } catch (IOException _) {
                return 0;
            }
        }

        // the first bytes of an answer: of its body, or of the file of an item stream it was written to
        private byte[] firstBytes(Response response) {
            byte[] body = response.body();
            if (body != null && body.length > 0) {
                return body;
            }
            if (file == null || file.getFile() == null) {
                return new byte[0];
            }
            return RequestSender.firstBytes(file.getFile(), FIRST_BYTES);
        }

        // a renewal that lost its lock sends nothing more: another instance may renew the refresh token now
        private void requireLock() {
            try {
                refreshing.lock().requireHeld();
            } catch (IllegalStateException e) {
                noMoreAttempts = true;
                throw new ExecutionException(e.getMessage());
            }
        }

        // a hop's request signed for this attempt, by its signer and with a new DPoP proof of its login's key; a signer
        // or a proof that fails is the request's failure, with no more attempts
        private Request signed(Hop hop, Request sending, boolean withSession) {
            try {
                Map<String, String> added = new LinkedHashMap<>();
                Logins.Session sent = withSession ? session : null;
                if (hop.signs()) {
                    added.putAll(prepared.sign(hop, sent, sending));
                }
                if (sent != null && sent.dpop() != null) {
                    added.put(Dpop.HEADER, sent.proof(hop.method().name(), hop.url()));
                }
                signedNames = added.keySet();
                return prepared.build(hop, sent, added);
            } catch (RuntimeException e) {
                noMoreAttempts = true;
                throw e;
            }
        }

        // the answer of a hop that has its place among those its host allows at once: from http, or from the fetcher
        // the request names
        private Response answerInPlace(Request sending, Hop hop) {
            if (prepared.fetching != null) {
                return fetched(sending, hop);
            }
            AtomicReference<Throwable> failure = new AtomicReference<>();
            Client sender = prepared.via != null ? prepared.via : client;
            BodyHandler<?> body = file == null ? new MemoryBodyHandler(most(), bound()) : handler();
            CompletableFuture<Response> sent = sender.sendAsync(sending, body);
            CompletableFuture<Response> answer = sent.exceptionally(throwable -> {
                failure.compareAndSet(null, throwable);
                throw unchecked(throwable);
            });
            try {
                return answer.get(settings.requestTimeout().toMillis(), TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                failure.compareAndSet(null, e);
                if (e instanceof InterruptedException || e instanceof TimeoutException) {
                    // a request that is not waited for any more is aborted
                    sent.cancel(true);
                }
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                // an answer dc does not read fails the request at once: the next attempt would get the same
                body.refusal().ifPresent(refusal -> {
                    throw refused(refusal, hop);
                });
                throw unchecked(failure.get());
            }
        }

        private ResponseRefusedException refused(ResponseRefusedException refusal, Hop hop) {
            noMoreAttempts = true;
            return refusal.from(origin(hop.url()));
        }

        // the most decoded bytes of an answer: of a request of a login, of the file of an item stream, or else of a
        // body held in memory
        private long most() {
            if (prepared.ofALogin) {
                return Math.min(LOGIN_MAX_BYTES, settings.maxBodyBytes());
            }
            return file != null ? settings.maxStreamBytes() : settings.maxBodyBytes();
        }

        private String bound() {
            if (prepared.ofALogin && LOGIN_MAX_BYTES <= settings.maxBodyBytes()) {
                return "the most of an answer to a login";
            }
            return file != null ? Settings.MAX_STREAM_BYTES : Settings.MAX_BODY_BYTES;
        }

        // the answer of the fetcher of a provider, on a thread of its own, cancelled when it takes longer than the
        // request timeout; its body to the file of an item stream, or into memory, and a file it gave deleted. A
        // fetcher follows no redirect: one it gives is followed by dc, with the same fetcher
        private Response fetched(Request sending, Hop hop) {
            Fetching fetching = prepared.fetching;
            Fetcher fetcher;
            try {
                fetcher = fetchers.fetcher(fetching.fetcher());
            } catch (RuntimeException e) {
                // a fetcher that could not be opened is not tried again
                noMoreAttempts = true;
                throw e;
            }
            FetchRequest fetchRequest = new FetchRequest(sending.method().name(), URI.create(sending.url()),
                    sending.headers().asMap(), prepared.bodyBytes(hop), fetching.options(), attempt);
            FetchTask task = new FetchTask(() -> fetcher.fetch(fetchRequest));
            Thread.ofVirtual().name("dc-fetch-" + fetching.fetcher()).start(task);
            io.descoped.dc.api.fetch.Fetched fetched;
            try {
                fetched = task.get(settings.requestTimeout().toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                task.abandon();
                Thread.currentThread().interrupt();
                throw new ExecutionException(e);
            } catch (TimeoutException e) {
                task.abandon();
                throw new ExecutionException(e);
            } catch (java.util.concurrent.ExecutionException e) {
                if (e.getCause() instanceof BodyTooLargeException) {
                    // the fetcher read more of the document than dc takes: as a body of http over the most
                    throw refused(ResponseRefusedException.tooLarge(most(), bound()), hop);
                }
                throw unchecked(e.getCause());
            }
            if (fetched == null) {
                throw new ExecutionException("The fetcher " + fetching.fetcher() + " gave nothing");
            }
            ended(fetched.finalUrl(), hop);
            statusless = fetched.status().isEmpty();
            contentType = fetched.contentType().orElse(null);
            details = fetched.details();
            FileBodyHandler bodyFile = file == null ? null : handler();
            byte[] body;
            try {
                body = body(fetched, bodyFile, most(), bound());
            } catch (ResponseRefusedException e) {
                throw refused(e, hop);
            }
            return new FetchedResponse(fetched.finalUrl().toString(), new Headers(fetched.headers()),
                    fetched.status(), body, bodyFile, contentType);
        }

        // a fetcher that ended at another URL than the one it was given (a page's script led it there; a fetcher
        // follows no redirect) gives a document of that URL, which is held as a hop of a redirect is, in the same
        // order: for a crawl, one the crawl may fetch (its scope, robots.txt), then an address dc reaches, by the
        // rule of a hop through a fetcher (guarded): a refused address fails the request, a name that cannot be
        // resolved the attempt. What it gave is not taken
        private void ended(URI url, Hop hop) {
            String at = url.toString();
            if (at.equals(hop.url()) || URI.create(hop.url()).equals(url)) {
                return;
            }
            String refused = prepared.crawling == null ? null : prepared.crawling.hop().apply(at);
            if (refused != null) {
                throw refusedRedirect(refused, "The fetcher " + prepared.fetching.fetcher() + " ended at "
                        + origin(at) + (DISALLOWED.equals(refused) ? ", where robots.txt disallows the crawl"
                        : ", which leaves what the crawl fetches"));
            }
            guarded(new Hop(at, hop.method(), hop.shared(), hop.session(), hop.signs(), hop.own()));
        }

        // the body of a fetch, in memory, or written to the file of an item stream (empty in memory then); a file
        // the fetcher gave is dc's, and is deleted once it is read
        private static byte[] body(io.descoped.dc.api.fetch.Fetched fetched, FileBodyHandler bodyFile, long most,
                                   String bound) {
            Path given = fetched.file().orElse(null);
            try {
                byte[] bytes = given == null ? fetched.bytes().orElseThrow() : null;
                if ((given == null ? bytes.length : Files.size(given)) > most) {
                    throw ResponseRefusedException.tooLarge(most, bound);
                }
                if (bodyFile == null) {
                    return given == null ? bytes : Files.readAllBytes(given);
                }
                try (OutputStream out = Files.newOutputStream(bodyFile.getFile(), StandardOpenOption.WRITE,
                        StandardOpenOption.TRUNCATE_EXISTING)) {
                    if (given == null) {
                        out.write(bytes);
                    } else {
                        Files.copy(given, out);
                    }
                }
                return new byte[0];
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            } finally {
                FetchTask.delete(fetched);
            }
        }

        // a file receives one attempt's body: a later attempt writes the file again from the start
        private FileBodyHandler handler() {
            if (!file.claim()) {
                file = file.restart();
                file.claim();
            }
            return file;
        }

        private static RuntimeException unchecked(Throwable throwable) {
            if (throwable instanceof RuntimeException runtimeException) {
                return runtimeException;
            }
            if (throwable instanceof Error error) {
                throw error;
            }
            return new ExecutionException(throwable);
        }

        private void nap() {
            try {
                Thread.sleep(settings.nap());
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            }
        }

        private void sleep(Duration wait) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ExecutionException(e);
            }
        }
    }
}
