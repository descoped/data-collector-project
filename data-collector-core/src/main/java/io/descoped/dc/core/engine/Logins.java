package io.descoped.dc.core.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.api.error.ExecutionException;
import io.descoped.dc.api.model.Form;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.LoginRequest;
import io.descoped.dc.api.model.Method;
import io.descoped.dc.api.model.Next;
import io.descoped.dc.api.model.OAuthLogin;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.RequestLogin;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.plan.ModelChecks;
import io.descoped.dc.api.security.Masking;
import io.descoped.dc.core.value.ValueText;
import io.descoped.dc.core.value.Values;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The logins of a run ({@code auth}): each runs before the first request that uses it, once for the run, and the
 * headers it gives are shared by every request that uses it.
 * <p>
 * A login by requests runs its requests in order, each sent as a request function's is ({@link RequestSender}), with
 * its own lines alone, and with the headers of the login it names ({@code auth} in a request of a login); a request
 * sees the run's variables and the {@code next} values of the requests before it, and its own {@code next} values are
 * read from its response, each seeing those before it. Then the login's headers are filled from them. Its
 * {@code expires} gives how many seconds, from the start of the login, its headers hold; the earliest of several wins.
 * <p>
 * An {@code oauth} login of the JWT bearer kind reads the metadata of its issuer once for the run (RFC 8414
 * {@code /.well-known/oauth-authorization-server}, or, when that is answered {@code 404} or {@code 410}, OpenID
 * Connect's {@code /.well-known/openid-configuration}), whose {@code issuer} must be the login's exactly, and posts a
 * grant ({@link GrantSigner}) to the {@code https} {@code token_endpoint} it names, which may be at another origin, as
 * a form encoded strictly, {@code grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&assertion=...}; the
 * answer's {@code token_type} must be {@code Bearer}, and its {@code access_token} is the {@code Authorization: Bearer}
 * header the login gives, for {@code expires_in} seconds from the start of the login. These requests are tried again
 * after a {@code 429}, a {@code 5xx} other than {@code 501} or a failure without an answer, at most
 * {@value RequestSender#OAUTH_ATTEMPTS} times, each grant signed anew ({@link RequestSender#sendForOAuth}); any other
 * refusal, a refused grant among them, fails the login at once.
 * <p>
 * Renewal: a login runs again before the next request that uses it when less of its time is left than a tenth of it or
 * {@link #MARGIN}, whichever is less, so that no request goes out with headers that end on the way.
 * <p>
 * One at a time: a login has a lock, and a request that finds no headers, or headers that expired, takes it and runs
 * the login, unless another request ran it while it waited. A renewal ({@link #renew}, on a {@code 401}) runs the
 * login only when its headers are still those the refused request was sent with, so the requests that were refused
 * with the same headers wait for one login. A login that fails fails the request that ran it, which fails the run, and
 * every later request that needs it fails with the same cause, without running it again.
 * <p>
 * Its values are secret: the {@code next} values of a login are held here only, never in a function's variables, and
 * the names of its headers are masked wherever a run masks a secret header ({@link #headerNames}). In a dry run no
 * login runs: a request is made with each header of its login as {@link Masking#MASK}.
 */
final class Logins {

    /**
     * The most time before its end that a login is renewed.
     */
    static final Duration MARGIN = Duration.ofSeconds(30);

    private static final String AUTHORIZATION = "Authorization";
    private static final String JWT_BEARER = "urn:ietf:params:oauth:grant-type:jwt-bearer";
    private static final int NOT_FOUND = 404;
    private static final int GONE = 410;
    private static final String URL = "url";
    private static final String ASSERTION = "assertion";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final Map<String, Login> logins = new LinkedHashMap<>();
    private final Map<String, Holder> holders = new LinkedHashMap<>();
    private final QueryRunner queries;
    private final Values values;
    private final GrantSigner signer;
    private final boolean dry;
    private volatile Map<String, Object> runVariables = Map.of();

    /**
     * The logins of a run.
     *
     * @param logins      the specification's logins
     * @param queries     what reads a login's {@code next} values and its {@code expires}
     * @param values      what fills its headers
     * @param signer      what signs the grant of an {@code oauth} login
     * @param dry         whether the run is a dry run, which runs no login
     */
    Logins(List<Login> logins, QueryRunner queries, Values values, GrantSigner signer, boolean dry) {
        logins.forEach(login -> {
            this.logins.put(login.id(), login);
            holders.put(login.id(), new Holder());
        });
        this.queries = queries;
        this.values = values;
        this.signer = signer;
        this.dry = dry;
    }

    /**
     * The requests of a login: those of a login by requests, none of an {@code oauth} login, whose requests dc makes.
     *
     * @param login the login
     * @return the requests
     */
    static List<LoginRequest> requests(Login login) {
        return login instanceof RequestLogin requests ? requests.requests() : List.of();
    }

    /**
     * The headers a login gives, as the text writes them: those of a login by requests, and the
     * {@code Authorization} header of an {@code oauth} login.
     *
     * @param login the login
     * @return the names of the headers
     */
    static List<String> givenHeaders(Login login) {
        return switch (login) {
            case RequestLogin requests -> List.copyOf(requests.headers().keySet());
            case OAuthLogin _ -> List.of(AUTHORIZATION);
        };
    }

    /**
     * The names of the headers the logins give and those their requests fill from a value, which a run masks as it
     * masks a secret header.
     *
     * @param logins the logins
     * @return the names
     */
    static List<String> headerNames(List<Login> logins) {
        List<String> names = new ArrayList<>();
        logins.forEach(login -> {
            names.addAll(givenHeaders(login));
            // a login's own requests may send a value an earlier request of it gave, under any name: every header of
            // theirs that is filled from a value is masked, a header of plain text (a Content-Type) is not
            requests(login).forEach(request -> request.headers().forEach((name, values) -> {
                if (values.stream().anyMatch(Logins::filled)) {
                    names.add(name);
                }
            }));
        });
        return names;
    }

    // a value that is filled when the request is sent: a text with ${...} in it, a setting or a call
    private static boolean filled(Value value) {
        return !Values.names(value).isEmpty() || Values.readsSetting(value) || !Values.calls(value).isEmpty();
    }

    /**
     * Sets the run's variables, which a login sees: the specification's, evaluated, and the worker's.
     *
     * @param variables the variables
     */
    void runVariables(Map<String, Object> variables) {
        runVariables = Collections.unmodifiableMap(new LinkedHashMap<>(variables));
    }

    /**
     * Whether a request renews its login when it is answered {@code 401}: not in a dry run.
     *
     * @return {@code true} in a run
     */
    boolean renews() {
        return !dry;
    }

    /**
     * The headers of a login, running it first when it has not run or its headers expired.
     *
     * @param id     the login's id
     * @param sender what sends its requests
     * @return the session
     * @throws RuntimeException the failure of the login
     */
    Session session(String id, RequestSender sender) {
        if (dry) {
            return masked(logins.get(id));
        }
        Session current = holders.get(id).session;
        if (current != null && !current.expired()) {
            return current;
        }
        return run(id, sender, null);
    }

    /**
     * Runs a login again after a request sent with its headers was refused with {@code 401}, unless another request
     * renewed it since.
     *
     * @param id     the login's id
     * @param stale  the session the request was sent with
     * @param sender what sends its requests
     * @return the session to send the request with again
     * @throws RuntimeException the failure of the login
     */
    Session renew(String id, Session stale, RequestSender sender) {
        return run(id, sender, stale);
    }

    // under the login's lock: the session another request made while this one waited, or a new one
    private Session run(String id, RequestSender sender, Session stale) {
        Holder holder = holders.get(id);
        try {
            holder.lock.lockInterruptibly();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ExecutionException(e);
        }
        try {
            if (holder.failure != null) {
                throw failed(id, holder.failure);
            }
            Session current = holder.session;
            boolean renewed = current != null && (stale == null || current.generation() != stale.generation());
            if (renewed && !current.expired()) {
                return current;
            }
            long generation = current == null ? 1 : current.generation() + 1;
            try {
                holder.session = switch (logins.get(id)) {
                    case RequestLogin login -> login(login, sender, generation);
                    case OAuthLogin login -> oauth(login, holder, sender, generation);
                };
            } catch (RuntimeException e) {
                if (!Thread.currentThread().isInterrupted()) {
                    holder.failure = e;
                }
                throw failed(id, e);
            }
            return holder.session;
        } finally {
            holder.lock.unlock();
        }
    }

    private static ExecutionException failed(String id, RuntimeException cause) {
        return new ExecutionException("The login '" + id + "' failed", cause);
    }

    // the requests of the login in order, then its headers
    private Session login(RequestLogin login, RequestSender sender, long generation) {
        Instant started = Instant.now();
        Map<String, Object> variables = new LinkedHashMap<>(runVariables);
        Instant expires = null;
        for (LoginRequest request : login.requests()) {
            Request function = new Request(login.id(), List.of(), request.method(), request.url(), request.login(),
                    request.signer(), null, request.headers(), request.body(), request.retry(), request.accept(),
                    List.of());
            Fetched fetched = sender.sendForLogin(function, variables,
                    request.method() == Method.GET ? request.retry() : null);
            byte[] body = fetched.body();
            Doc document = Doc.of(body);
            for (Next next : request.next()) {
                variables.put(next.name(), queries.next(next, "the login '" + login.id() + "'", document, body,
                        variables));
            }
            if (request.expires() != null) {
                Instant at = at(started, seconds(queries.value(request.expires(), document, body, variables),
                        login.id()));
                if (at != null) {
                    expires = expires == null || at.isBefore(expires) ? at : expires;
                }
            }
        }
        Map<String, List<String>> headers = new LinkedHashMap<>();
        login.headers().forEach((name, written) -> written.forEach(value -> headers
                .computeIfAbsent(name, _ -> new ArrayList<>())
                .add(values.fill(value, variables, "headers[" + name + "]"))));
        return Session.of(generation, unmodifiable(headers), started, expires);
    }

    // the JWT bearer kind: the token endpoint from the issuer's metadata, read once, then a grant posted to it
    private Session oauth(OAuthLogin login, Holder holder, RequestSender sender, long generation) {
        Map<String, Object> variables = new LinkedHashMap<>(runVariables);
        String issuer = values.fill(login.issuer(), variables, "logins." + login.id() + ".issuer");
        if (!ModelChecks.isIssuer(issuer)) {
            throw new ExecutionException("The issuer of the login '" + login.id() + "' is not an issuer identifier:"
                    + " https://, a host, an optional port and path, no query and no fragment");
        }
        if (holder.tokenEndpoint == null) {
            holder.tokenEndpoint = tokenEndpoint(login.id(), issuer, sender);
        }
        Instant started = Instant.now();
        // the form encoded strictly; each attempt signs a grant of its own, with a new jti and iat
        Request token = new Request(login.id(), List.of(), Method.POST, new Template("${" + URL + "}"), null, null,
                null, Map.of(), new Form(new Template("grant_type=" + encoded(JWT_BEARER) + "&" + ASSERTION + "=${"
                + ASSERTION + "}")), null, List.of(), List.of());
        String endpoint = holder.tokenEndpoint;
        JsonNode answer = json(sender.sendForOAuth(token, () -> Map.of(URL, endpoint, ASSERTION,
                encoded(signer.sign(login, issuer, variables)))).body(), "The answer of the token endpoint of the"
                + " login '" + login.id() + "'");
        String type = text(answer, "token_type");
        if (type == null || !type.toLowerCase(Locale.ROOT).equals("bearer")) {
            throw new ExecutionException("The token of the login '" + login.id() + "' is not a bearer token");
        }
        String accessToken = text(answer, "access_token");
        if (accessToken == null || accessToken.isBlank()) {
            throw new ExecutionException("The answer of the token endpoint of the login '" + login.id() + "' has no"
                    + " access_token");
        }
        JsonNode expiresIn = answer.get("expires_in");
        Instant expires = expiresIn == null || expiresIn.isNull() ? null
                : at(started, seconds(expiresIn.isValueNode() ? expiresIn.asText() : null, login.id()));
        return Session.of(generation, Map.of(AUTHORIZATION, List.of("Bearer " + accessToken)), started, expires);
    }

    // a value of a form, encoded as application/x-www-form-urlencoded
    private static String encoded(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    // RFC 8414's metadata of the issuer, else, only when that is not there (404 or 410), OpenID Connect's; any other
    // failure, after the attempts a request dc makes is given, is the login's. The issuer it names must be the login's
    private static String tokenEndpoint(String id, String issuer, RequestSender sender) {
        RuntimeException failure = null;
        for (String url : metadata(issuer)) {
            JsonNode metadata;
            try {
                Request get = new Request(id, List.of(), Method.GET, new Template("${" + URL + "}"), null, null, null,
                        Map.of(), null, null, List.of(), List.of());
                metadata = json(sender.sendForOAuth(get, () -> Map.of(URL, url)).body(), "The metadata of the issuer"
                        + " of the login '" + id + "'");
            } catch (RequestSender.RefusedAnswerException e) {
                if (e.status() != NOT_FOUND && e.status() != GONE) {
                    throw new ExecutionException("The metadata of the issuer of the login '" + id + "' could not be"
                            + " read", e);
                }
                failure = failure == null ? e : failure;
                continue;
            } catch (RuntimeException e) {
                if (Thread.currentThread().isInterrupted()) {
                    throw e;
                }
                throw new ExecutionException("The metadata of the issuer of the login '" + id + "' could not be read",
                        e);
            }
            if (!issuer.equals(text(metadata, "issuer"))) {
                throw new ExecutionException("The metadata of the issuer of the login '" + id + "' names another"
                        + " issuer: it must name the login's exactly");
            }
            String endpoint = text(metadata, "token_endpoint");
            if (endpoint == null || !endpoint.startsWith("https://")) {
                throw new ExecutionException("The metadata of the issuer of the login '" + id + "' names no https"
                        + " token_endpoint");
            }
            return endpoint;
        }
        throw new ExecutionException("The metadata of the issuer of the login '" + id + "' could not be read",
                failure);
    }

    /**
     * Where the metadata of an issuer is: RFC 8414's well-known URI, which goes between the host and the path of the
     * issuer, then OpenID Connect's, which goes after the issuer.
     *
     * @param issuer the issuer
     * @return the URLs, in the order they are tried
     */
    static List<String> metadata(String issuer) {
        int path = issuer.indexOf('/', "https://".length());
        String origin = path < 0 ? issuer : issuer.substring(0, path);
        String rest = path < 0 ? "" : strip(issuer.substring(path));
        return List.of(origin + "/.well-known/oauth-authorization-server" + rest,
                strip(issuer) + "/.well-known/openid-configuration");
    }

    // a path or a URL without its trailing slash
    private static String strip(String text) {
        return text.endsWith("/") ? text.substring(0, text.length() - 1) : text;
    }

    // a JSON object, or the failure of what it is the answer of; the text itself is never in the message
    private static JsonNode json(byte[] body, String what) {
        try {
            JsonNode node = JSON.readTree(body);
            if (node != null && node.isObject()) {
                return node;
            }
        } catch (IOException _) {
            // not JSON
        }
        throw new ExecutionException(what + " is not a JSON object");
    }

    private static String text(JsonNode object, String field) {
        JsonNode node = object.get(field);
        return node == null || !node.isTextual() ? null : node.asText();
    }

    // a number of seconds, whole or not, that is not negative, or null when it is too many to count (the headers
    // then hold for the run); the value itself is never in the message
    private static Duration seconds(Object value, String id) {
        String text = ValueText.of(value);
        BigDecimal seconds;
        try {
            // an expires that found nothing is no number either
            seconds = new BigDecimal(text == null ? "" : text.trim());
        } catch (RuntimeException _) {
            throw new ExecutionException("The expires of the login '" + id + "' is not a number of seconds");
        }
        if (seconds.signum() < 0) {
            throw new ExecutionException("The expires of the login '" + id + "' is a negative number of seconds");
        }
        try {
            return Duration.ofMillis(seconds.movePointRight(3).setScale(0, RoundingMode.CEILING).longValueExact());
        } catch (ArithmeticException _) {
            return null;
        }
    }

    // when headers that hold for the given time expire; null, holding for the run, when a time is too long to count
    private static Instant at(Instant started, Duration holds) {
        if (holds == null) {
            return null;
        }
        try {
            return started.plus(holds);
        } catch (DateTimeException | ArithmeticException _) {
            return null;
        }
    }

    // a dry run's session: each header of the login masked, never expiring
    private static Session masked(Login login) {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        switch (login) {
            case RequestLogin requests -> requests.headers().forEach((name, values) -> headers.put(name,
                    values.stream().map(_ -> Masking.MASK).toList()));
            case OAuthLogin _ -> headers.put(AUTHORIZATION, List.of(Masking.MASK));
        }
        return new Session(0, unmodifiable(headers), null, null);
    }

    private static Map<String, List<String>> unmodifiable(Map<String, List<String>> headers) {
        Map<String, List<String>> copy = new LinkedHashMap<>();
        headers.forEach((name, values) -> copy.put(name, List.copyOf(values)));
        return Collections.unmodifiableMap(copy);
    }

    /**
     * What a login gave: its headers, filled in, until they expire.
     *
     * @param generation which run of the login gave it, from 1; 0 in a dry run
     * @param headers    the headers, by name
     * @param expires    when they expire, or {@code null} when they hold for the run
     * @param renews     when the login runs again before the next request that uses it, a margin before they expire,
     *                   or {@code null} when they hold for the run
     */
    record Session(long generation, Map<String, List<String>> headers, Instant expires, Instant renews) {

        /**
         * A session whose headers hold from the start of its login until they expire, renewed when less is left than a
         * tenth of that time or {@link #MARGIN}, whichever is less.
         *
         * @param generation which run of the login gave it
         * @param headers    the headers
         * @param started    when the login started
         * @param expires    when they expire, or {@code null}
         * @return the session
         */
        static Session of(long generation, Map<String, List<String>> headers, Instant started, Instant expires) {
            if (expires == null) {
                return new Session(generation, headers, null, null);
            }
            Duration life = Duration.between(started, expires);
            Duration tenth = life.dividedBy(10);
            return new Session(generation, headers, expires, expires.minus(tenth.compareTo(MARGIN) < 0 ? tenth
                    : MARGIN));
        }

        /**
         * Whether the headers are to be renewed: they expired, or less of their time is left than the margin.
         *
         * @return {@code true} when they are
         */
        boolean expired() {
            return renews != null && !Instant.now().isBefore(renews);
        }

        /**
         * Shows the generation and the names of the headers, never their values.
         *
         * @return the text
         */
        @Override
        public String toString() {
            return "Session[generation=" + generation + ", headers=" + headers.keySet() + ", expires=" + expires
                    + ", renews=" + renews + "]";
        }
    }

    // the session of a login, its lock, its failure, and the token endpoint of an oauth login, read once
    private static final class Holder {
        private final ReentrantLock lock = new ReentrantLock();
        private volatile Session session;
        private RuntimeException failure;
        private String tokenEndpoint;
    }
}
