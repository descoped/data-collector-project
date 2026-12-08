package io.descoped.dc.core.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.api.error.ExecutionException;
import io.descoped.dc.api.model.Accept;
import io.descoped.dc.api.model.ClientProof;
import io.descoped.dc.api.model.JourneyLogin;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.LoginRequest;
import io.descoped.dc.api.model.Method;
import io.descoped.dc.api.model.Next;
import io.descoped.dc.api.model.OAuthGrant;
import io.descoped.dc.api.model.OAuthLogin;
import io.descoped.dc.api.model.OAuthProfile;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.RequestLogin;
import io.descoped.dc.api.model.StatusRange;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.TokenBinding;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.plan.ModelChecks;
import io.descoped.dc.api.signing.SigningKey;
import io.descoped.dc.core.credential.CredentialStore;
import io.descoped.dc.core.http.Client;
import io.descoped.dc.core.limits.Renewals;
import io.descoped.dc.core.security.Masking;
import io.descoped.dc.core.value.EvaluationException;
import io.descoped.dc.core.value.ValueText;
import io.descoped.dc.core.value.Values;
import io.descoped.dc.core.value.WipedText;
import io.descoped.secrets.api.Secret;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.HttpCookie;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;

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
 * An {@code oauth} login reads the metadata of its issuer once for the run (RFC 8414
 * {@code /.well-known/oauth-authorization-server}, else OpenID Connect's {@code /.well-known/openid-configuration}),
 * whose {@code issuer} must be the login's exactly and whose endpoints must be {@code https}, and posts a form to the
 * {@code token_endpoint} it names (to its {@code mtls_endpoint_aliases} for {@code client tls}, when it has them),
 * each name and value URL-encoded: {@code grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer} and the
 * {@code assertion} ({@link GrantSigner}) for the JWT bearer grant; {@code grant_type=client_credentials}, its
 * {@code scope} and {@code resource}s for the client credentials grant, with the client's proof: a client assertion
 * ({@code private_key_jwt}) for a certificate or a key, {@code Authorization: Basic} for a secret (the only place a
 * client secret goes), {@code client_id} over mutual TLS with the bundle for {@code client tls}. Before any login runs,
 * each credential must be bound to its login's issuer ({@link #requireBoundCredentials}). The answer's
 * {@code token_type} must be {@code Bearer}, and its {@code access_token} is the {@code Authorization: Bearer} header
 * the login gives, for {@code expires_in} seconds from the start of the login. These requests are tried again after a
 * {@code 429}, a {@code 5xx} other than {@code 501} or a failure without an answer, at most
 * {@value RequestSender#OAUTH_ATTEMPTS} times, each grant and client assertion signed anew
 * ({@link RequestSender#sendForOAuth}). A redirect fails the login (dc follows none); an error answer fails it with
 * its status and its {@code error}, which is logged with the {@code error_description}, every value the login sent
 * masked out of it.
 * <p>
 * Renewal: a login runs again before the next request that uses it when less of its time is left than a tenth of it or
 * {@link #MARGIN}, whichever is less, so that no request goes out with headers that end on the way.
 * <p>
 * A login from a journey ({@code auth name from journey}) does not run here: its journey gives it the cookies of its
 * browser when its steps in the browser end ({@link #journeyEnded}), and a journey that leaves it none of its origins
 * fails there ({@code journey.no-session}). It is never run again, as a person may have been
 * needed: when its session ends (a cookie ends, or a request sent with it is answered {@code 401}) the request fails
 * with {@value #LOGIN_EXPIRED}, and so does the run; a later run resumes from the pages this one committed.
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
 * <p>
 * What is on the heap, and for how long ({@code docs/architecture.md}, Secrets in memory): a client secret and a
 * refresh token are opened into guarded memory and closed when the login ends; each token request is made as bytes,
 * wiped when it is over; the body of an answer is wiped once it is read. What stays are the session's headers and
 * cookies, and the {@code String}s that reading an answer and sending a header make.
 */
final class Logins {

    /**
     * The most time before its end that a login is renewed.
     */
    static final Duration MARGIN = Duration.ofSeconds(30);

    /**
     * The code of the end of a login from a journey's session, which is never run again.
     */
    static final String LOGIN_EXPIRED = "login.expired";

    private static final String AUTHORIZATION = "Authorization";
    private static final String JWT_BEARER_GRANT = "urn:ietf:params:oauth:grant-type:jwt-bearer";
    private static final String CLIENT_ASSERTION = "urn:ietf:params:oauth:client-assertion-type:jwt-bearer";
    private static final String GRANT_TYPE = "grant_type";
    private static final String URL = "url";
    private static final String BASIC = "basic";
    private static final String ASSERTION = "assertion";
    private static final String DPOP = "dpop";
    private static final String SET_COOKIE = "Set-Cookie";
    private static final String USE_DPOP_NONCE = "use_dpop_nonce";
    // the versions of TLS FAPI 2.0 takes
    private static final Set<String> FAPI_TLS = Set.of("TLSv1.2", "TLSv1.3");
    /**
     * How far an issuer's clock may be off dc's before dc warns: Maskinporten's limit.
     */
    static final Duration CLOCK_SKEW = Duration.ofSeconds(10);
    private static final String FIELD = "logins.";
    // a resource line's key in the form is the name, this and its index: each is sent under the name resource
    private static final char RESOURCE_SEPARATOR = '#';
    // an error code of OAuth 2.0 (RFC 6749 5.2): printable ASCII without " and \
    private static final Pattern OAUTH_ERROR = Pattern.compile("[\\x20-\\x21\\x23-\\x5B\\x5D-\\x7E]{1,64}");
    // the answers of an issuer's endpoints dc reads itself: a success, a redirect, which it does not follow, and an
    // error; a 429 and a 5xx are answered as every request's are, and tried again
    private static final List<Accept> ISSUER_ANSWERS = List.of(new Accept(List.of(new StatusRange(200, 399),
            new StatusRange(400, 428), new StatusRange(430, 499)), null));
    private static final Logger LOG = LoggerFactory.getLogger(Logins.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final Map<String, Login> logins = new LinkedHashMap<>();
    private final Map<String, Holder> holders = new LinkedHashMap<>();
    // the Accept dc sends with each request of a login by requests when the text sets none
    private final Map<LoginRequest, String> accepts = new HashMap<>();
    private final QueryRunner queries;
    private final Values values;
    private final GrantSigner signer;
    private final CredentialStore credentials;
    private final Function<String, Client> tlsClients;
    private final Renewals renewals;
    private final BiPredicate<String, String> origins;
    private final boolean dry;
    private volatile Map<String, Object> runVariables = Map.of();
    // the refresh tokens the run holds, given back when it ends
    private final List<Renewals.Held> held = new ArrayList<>();

    /**
     * The logins of a run.
     *
     * @param logins      the specification's logins
     * @param queries     what reads a login's {@code next} values and its {@code expires}
     * @param values      what fills its headers
     * @param signer      what signs the grant and the client assertion of an {@code oauth} login
     * @param credentials the worker's credentials: the secrets and the issuers each credential is bound to
     * @param tlsClients  a client that offers a certificate bundle in TLS, by the bundle's name, or {@code null}
     *                    when the bundle is not loaded; made for {@code client tls}
     * @param renewals    the refresh tokens the runs of the registry of host limiters use, and the locks of their
     *                    renewals
     * @param origins     whether a URL goes to an origin of a login, by the login's id: its cookies go there only
     * @param dry         whether the run is a dry run, which runs no login
     */
    Logins(List<Login> logins, QueryRunner queries, Values values, GrantSigner signer, CredentialStore credentials,
           Function<String, Client> tlsClients, Renewals renewals, BiPredicate<String, String> origins,
           boolean dry) {
        AcceptDefaults defaults = new AcceptDefaults(queries.compiled());
        logins.forEach(login -> {
            this.logins.put(login.id(), login);
            holders.put(login.id(), new Holder());
            requests(login).forEach(request -> accepts.put(request, defaults.of(request)));
        });
        this.queries = queries;
        this.values = values;
        this.signer = signer;
        this.credentials = credentials;
        this.tlsClients = tlsClients;
        this.renewals = renewals;
        this.origins = origins;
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
            case OAuthLogin oauth -> oauth.binding() == TokenBinding.DPOP ? List.of(AUTHORIZATION, Dpop.HEADER)
                    : List.of(AUTHORIZATION);
            // a login from a journey gives the cookies of the journey's session, and no header
            case JourneyLogin _ -> List.of();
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

    // a value that is filled when the request is sent: a text with ${...} in it, a setting, a secret or a call
    private static boolean filled(Value value) {
        return !Values.names(value).isEmpty() || Values.readsSetting(value) || Values.readsSecret(value)
                || !Values.calls(value).isEmpty();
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
                    case JourneyLogin login -> throw sessionEnded(login, current);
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

    /**
     * The ids of the logins from a journey ({@code auth name from journey}).
     *
     * @param journey the id of the journey
     * @return the ids, in the order of the logins
     */
    List<String> fromJourney(String journey) {
        return logins.values().stream().filter(login -> login instanceof JourneyLogin from
                && from.journey().equals(journey)).map(Login::id).toList();
    }

    /**
     * Gives a login from a journey its session: the cookies the journey's browser holds when its steps in the browser
     * end, kept as a login by requests keeps the cookies of its answers, and sent where both their rules and the
     * login's origins allow. The session ends with the earliest end of a cookie; it is never run again
     * ({@link #run}). A login that is left no cookie of its origins is given no session.
     *
     * @param id      the id of the login
     * @param held    the cookies the browser holds for the origins
     * @param origins the login's origins, as URLs: the source's and those it lists
     * @return whether the login was given a cookie
     */
    boolean journeyEnded(String id, List<HttpCookie> held, List<URI> origins) {
        Holder holder = holders.get(id);
        holder.lock.lock();
        try {
            Instant now = Instant.now();
            LoginCookies cookies = new LoginCookies(url -> this.origins.test(id, url));
            cookies.held(held, origins, now);
            if (cookies.isEmpty()) {
                return false;
            }
            holder.session = Session.of(1, Map.of(), Set.of(), now, cookies.earliestEnd(), null, null, cookies);
            return true;
        } finally {
            holder.lock.unlock();
        }
    }

    // a login from a journey is never run again: a person may have been needed, and is not here. Before the journey
    // gave its session, nothing has it; after, its session ended (a cookie ended, or a request with it was answered
    // 401), and the run ends: a later run resumes from the pages it committed
    private static ExecutionException sessionEnded(JourneyLogin login, Session current) {
        if (current == null) {
            return new ExecutionException("The login '" + login.id() + "' is the session of the journey "
                    + login.journey() + ", which has not ended its steps in the browser");
        }
        return new ExecutionException(LOGIN_EXPIRED + ": The session of the login '" + login.id() + "' from the"
                + " journey " + login.journey() + " has ended, and a login from a journey is not run again: a person"
                + " may be needed. A later run resumes from the pages this run committed");
    }

    // the requests of the login in order, then its headers
    private Session login(RequestLogin login, RequestSender sender, long generation) {
        Instant started = Instant.now();
        Map<String, Object> variables = new LinkedHashMap<>(runVariables);
        Instant expires = null;
        // the cookies its own responses on its origins set, which its later requests to them carry
        LoginCookies cookies = new LoginCookies(url -> origins.test(login.id(), url));
        for (LoginRequest request : login.requests()) {
            Request function = new Request(login.id(), List.of(), request.method(), request.url(), request.login(),
                    request.signer(), null, request.headers(), request.body(), request.retry(), request.accept(),
                    List.of());
            Fetched fetched = sender.sendForLogin(function, accepts.get(request), variables,
                    request.method() == Method.GET ? request.retry() : null, cookies);
            try {
                // the cookies of the answer at the end of its redirects, each hop's taken as it was followed
                cookies.take(fetched.info().finalUrl(), headers(fetched, SET_COOKIE), Instant.now());
                Doc document = fetched.document();
                for (Next next : request.next()) {
                    variables.put(next.name(), queries.next(next, "the login '" + login.id() + "'", document,
                            document, variables));
                }
                if (request.expires() != null) {
                    Instant at = at(started, seconds(queries.value(request.expires(), document, document, variables),
                            login.id()));
                    if (at != null) {
                        expires = expires == null || at.isBefore(expires) ? at : expires;
                    }
                }
            } finally {
                // what the login reads of the answer is read, and the answer may hold a token
                wipe(fetched);
            }
        }
        Map<String, List<String>> headers = new LinkedHashMap<>();
        Set<String> secrets = new LinkedHashSet<>();
        login.headers().forEach((name, written) -> written.forEach(value -> headers
                .computeIfAbsent(name, _ -> new ArrayList<>())
                .add(values.fill(value, variables, "headers[" + name + "]", secrets::add))));
        // the earliest end of a cookie ends the session too
        Instant cookiesEnd = cookies.earliestEnd();
        if (cookiesEnd != null && (expires == null || cookiesEnd.isBefore(expires))) {
            expires = cookiesEnd;
        }
        return Session.of(generation, unmodifiable(headers), secrets, started, expires, null, null,
                cookies.isEmpty() ? null : cookies.copy());
    }

    // an oauth login: the issuer's metadata, read once, then a token request to its token endpoint (its mTLS alias
    // for client tls), with the grant and the proof of the client, and a DPoP proof for bind dpop; a refresh token is
    // read under the lock of its renewal, and a rotated one written back before the new access token is used
    private Session oauth(OAuthLogin login, Holder holder, RequestSender sender, long generation) {
        Map<String, Object> variables = new LinkedHashMap<>(runVariables);
        String id = login.id();
        String issuer = issuer(login, variables);
        boolean fapi = login.profile() == OAuthProfile.FAPI_2;
        if (holder.endpoints == null) {
            holder.endpoints = endpoints(id, issuer, sender, holder, fapi);
        }
        Endpoints endpoints = holder.endpoints;
        requireBinding(login, endpoints, fapi);
        ClientProof proof = login.client();
        // the secrets the client id reads; each attempt adds those of its form, and is checked before it is sent
        Set<String> clientSecrets = new LinkedHashSet<>();
        String clientId = values.fill(login.clientId(), variables, FIELD + id + ".clientId", clientSecrets::add);
        if (proof.signs() && holder.key == null) {
            holder.key = signer.key(id, proof);
        }
        if (fapi) {
            signer.requireFapiStrength(id, proof, holder.key);
        }
        String algorithm = proof.signs() ? GrantSigner.algorithm(id, holder.key, endpoints.algorithms(), fapi) : null;
        if (login.binding() == TokenBinding.DPOP && holder.dpop == null) {
            holder.dpop = Dpop.make();
        }
        Dpop dpop = holder.dpop;
        String url = proof.kind() == ClientProof.Kind.TLS && endpoints.mtlsToken() != null ? endpoints.mtlsToken()
                : endpoints.token();
        try (Renewals.Held lock = login.grant() == OAuthGrant.REFRESH_TOKEN ? renewal(id, login.refreshToken())
                : null; Sent sent = new Sent()) {
            RequestSender.Refreshing refreshing = lock == null ? null
                    : new RequestSender.Refreshing(login.refreshToken(), lock);
            // opened under the lock: another instance may have rotated it since. It stays in guarded memory
            Secret refresh = login.grant() == OAuthGrant.REFRESH_TOKEN
                    ? sent.guard(refreshToken(id, login.refreshToken())) : null;
            Map<String, List<Value>> headers = new LinkedHashMap<>();
            if (proof.kind() == ClientProof.Kind.SECRET) {
                headers.put(AUTHORIZATION, List.of(new Template("${" + BASIC + "}")));
            }
            if (dpop != null) {
                headers.put(Dpop.HEADER, List.of(new Template("${" + DPOP + "}")));
            }
            // made anew for each attempt: a grant, a client assertion and a DPoP proof are never sent twice
            Supplier<RequestSender.OAuthAttempt> attempt = () -> {
                Set<String> secrets = new LinkedHashSet<>(clientSecrets);
                Map<String, String> form = form(login, proof, issuer, clientId, variables, holder.key, algorithm,
                        secrets::add);
                credentials.requireBound(secrets, url);
                Map<String, Object> filled = new LinkedHashMap<>();
                filled.put(URL, url);
                form.values().stream().filter(Objects::nonNull).forEach(value -> {
                    sent.add(value);
                    sent.add(encode(value));
                });
                if (proof.kind() == ClientProof.Kind.SECRET) {
                    Secret secret = sent.guard(credentials.open(proof.name()));
                    String basic = secret.withChars(chars -> FormEncoding.basic(clientId, CharBuffer.wrap(chars)));
                    sent.add(basic);
                    filled.put(BASIC, basic);
                }
                if (dpop != null) {
                    String made = dpop.proof("POST", url, null);
                    sent.add(made);
                    filled.put(DPOP, made);
                }
                byte[] body = refresh == null ? formBytes(form, null)
                        : refresh.withChars(token -> formBytes(form, CharBuffer.wrap(token)));
                return new RequestSender.OAuthAttempt(filled, body);
            };
            Request token = new Request(id, List.of(), Method.POST, new Template("${" + URL + "}"), null, null, null,
                    headers, null, null, ISSUER_ANSWERS, List.of());
            Client via = proof.kind() == ClientProof.Kind.TLS ? tlsClient(id, holder, proof.name()) : null;
            Instant started = Instant.now();
            Fetched fetched = sender.sendForOAuth(token, attempt, via, refreshing);
            try {
                answered(id, holder, fetched, url, fapi);
                if (dpop != null && useNonce(fetched, url, dpop)) {
                    // the issuer asks for its nonce: once more, with a new proof that carries it
                    if (LOG.isInfoEnabled()) {
                        LOG.info("The token endpoint of the login '{}' asks for its DPoP nonce: sent again once with"
                                + " it", id);
                    }
                    started = Instant.now();
                    wipe(fetched);
                    fetched = sender.sendForOAuth(token, attempt, via, refreshing);
                    answered(id, holder, fetched, url, fapi);
                }
                int status = fetched.response().statusCode();
                if (status >= 300) {
                    throw refused(id, status, fetched.body(), sent);
                }
                JsonNode answer = json(fetched.body(), "The answer of the token endpoint of the login '" + id + "'");
                if (refresh != null) {
                    // first of all: the issuer has taken the refresh token, and a new one it gives is the only one
                    // that works now, whatever else of the answer fails the login
                    rotated(id, login.refreshToken(), refresh, text(answer, "refresh_token"));
                }
                String type = text(answer, "token_type");
                String expected = dpop != null ? "dpop" : "bearer";
                if (type == null || !type.toLowerCase(Locale.ROOT).equals(expected)) {
                    throw new ExecutionException("The token of the login '" + id + "' is not a "
                            + (dpop != null ? "DPoP token: the issuer did not bind it to dc's key (bind dpop)"
                            : "bearer token"));
                }
                String accessToken = text(answer, "access_token");
                if (accessToken == null || accessToken.isBlank()) {
                    throw new ExecutionException("The answer of the token endpoint of the login '" + id + "' has no"
                            + " access_token");
                }
                JsonNode expiresIn = answer.get("expires_in");
                Instant expires = expiresIn == null || expiresIn.isNull() ? null
                        : at(started, seconds(expiresIn.isValueNode() ? expiresIn.asText() : null, id));
                // the header holds the token; of a DPoP login the session keeps its hash, which a proof binds, and no
                // second copy of the token
                return Session.of(generation, Map.of(AUTHORIZATION, List.of((dpop != null ? "DPoP " : "Bearer ")
                        + accessToken)), Set.of(), started, expires, dpop,
                        dpop != null ? Dpop.ath(accessToken) : null, null);
            } finally {
                wipe(fetched);
            }
        }
    }

    // the body of an answer that may hold a token, wiped once it is read: dc's one array of it
    private static void wipe(Fetched fetched) {
        byte[] body = fetched.body();
        if (body != null) {
            Arrays.fill(body, (byte) 0);
        }
    }

    // the binding the issuer's metadata must offer, and under fapi 2 its algorithms of DPoP; checked before any
    // credential is sent
    private static void requireBinding(OAuthLogin login, Endpoints endpoints, boolean fapi) {
        String id = login.id();
        if (login.binding() == TokenBinding.TLS && !endpoints.tlsBound()) {
            throw new ExecutionException("The login '" + id + "' binds its token to a certificate (bind tls), and the"
                    + " issuer does not bind tokens to certificates: its metadata has no"
                    + " tls_client_certificate_bound_access_tokens true");
        }
        if (login.binding() == TokenBinding.DPOP && (fapi || endpoints.dpopAlgorithms() != null)
                && (endpoints.dpopAlgorithms() == null || !endpoints.dpopAlgorithms().contains(Dpop.ALGORITHM))) {
            throw new ExecutionException("The login '" + id + "' binds its token with DPoP (bind dpop), and the issuer"
                    + " does not take DPoP with " + Dpop.ALGORITHM + ": its metadata's"
                    + " dpop_signing_alg_values_supported");
        }
    }

    // the lock of the renewal of a refresh token across instances; the login fails without it
    private Renewals.Held renewal(String id, String name) {
        try {
            return renewals.renewal(name);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ExecutionException(e);
        } catch (IllegalStateException e) {
            throw new ExecutionException("The login '" + id + "' cannot renew its token: " + e.getMessage());
        }
    }

    // the refresh token, read from the worker's secrets provider into guarded memory
    private Secret refreshToken(String id, String name) {
        try {
            return credentials.open(name);
        } catch (EvaluationException e) {
            throw new ExecutionException("The refresh token of the login '" + id + "' cannot be read: "
                    + e.getMessage());
        }
    }

    // a refresh token the issuer rotated is written back before the new access token is used; when the write fails
    // the login fails, and the vault holds a token the issuer has seen used
    private void rotated(String id, String name, Secret sent, String given) {
        if (given == null || given.isEmpty()
                || sent.withChars(chars -> given.contentEquals(CharBuffer.wrap(chars)))) {
            return;
        }
        try {
            credentials.write(name, given);
        } catch (RuntimeException e) {
            throw new ExecutionException("The login '" + id + "' got a new refresh token from its issuer and could not"
                    + " write it to the worker's secrets provider: the secret '" + name + "' holds a used refresh"
                    + " token, which the issuer may refuse, and the new access token is not used ("
                    + e.getMessage() + ")");
        }
        if (LOG.isInfoEnabled()) {
            LOG.info("The login '{}' wrote the refresh token its issuer rotated to the secret '{}'", id, name);
        }
    }

    // what every answer of the issuer is checked for: under fapi 2, TLS 1.2 or 1.3; its clock; a DPoP nonce it gives
    private void answered(String id, Holder holder, Fetched fetched, String url, boolean fapi) {
        if (fapi) {
            requireTls(id, fetched);
        }
        clock(id, holder, fetched);
        if (holder.dpop != null) {
            fetched.response().headers().allValues(Dpop.NONCE_HEADER).stream().findFirst()
                    .ifPresent(nonce -> holder.dpop.nonce(url, nonce));
        }
    }

    // an answer of the token endpoint that asks for a DPoP nonce (RFC 9449 8): 400 use_dpop_nonce, with the nonce
    private static boolean useNonce(Fetched fetched, String url, Dpop dpop) {
        if (fetched.response().statusCode() != 400) {
            return false;
        }
        String nonce = first(fetched, Dpop.NONCE_HEADER);
        if (nonce == null || !USE_DPOP_NONCE.equals(errorCode(fetched.body()))) {
            return false;
        }
        return dpop.nonce(url, nonce);
    }

    // FAPI 2.0: an issuer's answer came over TLS 1.2 or 1.3
    private static void requireTls(String id, Fetched fetched) {
        String protocol = fetched.response().tlsProtocol().orElse(null);
        if (protocol == null || !FAPI_TLS.contains(protocol)) {
            throw new ExecutionException("The issuer of the login '" + id + "' answered over "
                    + (protocol == null ? "no TLS dc can tell" : protocol) + ": FAPI 2.0 takes TLS 1.2 or 1.3");
        }
    }

    // an issuer's clock more than CLOCK_SKEW off dc's, by its Date: what dc signs holds iat and exp from dc's clock,
    // which the issuer may refuse; warned once a run
    private static void clock(String id, Holder holder, Fetched fetched) {
        String date = first(fetched, "Date");
        if (date == null || holder.clockWarned) {
            return;
        }
        Instant theirs;
        try {
            theirs = ZonedDateTime.parse(date, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
        } catch (DateTimeException _) {
            return;
        }
        Duration off = Duration.between(Instant.now(), theirs).abs();
        if (off.compareTo(CLOCK_SKEW) > 0) {
            holder.clockWarned = true;
            LOG.warn("The clock of the issuer of the login '{}' is {} seconds off dc's, by its Date: an issuer may"
                    + " refuse what dc signs (iat, exp) when the clocks differ by more than {} seconds", id,
                    off.toSeconds(), CLOCK_SKEW.toSeconds());
        }
    }

    private static String first(Fetched fetched, String header) {
        for (Map.Entry<String, List<String>> entry : fetched.response().headers().asMap().entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(header) && !entry.getValue().isEmpty()) {
                return entry.getValue().getFirst();
            }
        }
        return null;
    }

    private static List<String> headers(Fetched fetched, String header) {
        List<String> all = new ArrayList<>();
        fetched.response().headers().asMap().forEach((name, values) -> {
            if (name != null && name.equalsIgnoreCase(header)) {
                all.addAll(values);
            }
        });
        return all;
    }

    // the OAuth error code of an answer, or null
    private static String errorCode(byte[] body) {
        try {
            JsonNode answer = JSON.readTree(body);
            return answer != null && answer.isObject() ? text(answer, "error") : null;
        } catch (IOException _) {
            return null;
        }
    }

    // the form of a token request: the grant, and the client's proof when it goes in the form; the refresh token's
    // value is null, as it is written from guarded memory when the form is encoded (formBytes)
    private Map<String, String> form(OAuthLogin login, ClientProof proof, String issuer, String clientId,
                                     Map<String, Object> variables, SigningKey key, String algorithm,
                                     Consumer<String> read) {
        String id = login.id();
        Map<String, String> form = new LinkedHashMap<>();
        if (login.grant() == OAuthGrant.JWT_BEARER) {
            form.put(GRANT_TYPE, JWT_BEARER_GRANT);
            form.put(ASSERTION, signer.grant(login, issuer, variables, key, algorithm, read));
            return form;
        }
        if (login.grant() == OAuthGrant.REFRESH_TOKEN) {
            form.put(GRANT_TYPE, "refresh_token");
            form.put("refresh_token", null);
        } else {
            form.put(GRANT_TYPE, "client_credentials");
        }
        if (login.scope() != null) {
            form.put("scope", values.fill(login.scope(), variables, FIELD + id + ".scope", read));
        }
        for (int i = 0; i < login.resources().size(); i++) {
            form.put("resource" + RESOURCE_SEPARATOR + i, values.fill(login.resources().get(i), variables,
                    FIELD + id + ".resources[" + i + "]", read));
        }
        switch (proof.kind()) {
            case CERTIFICATE, KEY -> {
                form.put("client_assertion_type", CLIENT_ASSERTION);
                form.put("client_assertion", signer.assertion(id, clientId, issuer, key, algorithm));
            }
            case TLS -> form.put("client_id", clientId);
            // the client secret goes in Authorization: Basic, never in the form
            case SECRET -> {
                // nothing in the form
            }
        }
        return form;
    }

    // the issuer of a login, filled in, which must be an issuer identifier
    private String issuer(OAuthLogin login, Map<String, Object> variables) {
        String issuer = values.fillPublic(login.issuer(), variables, FIELD + login.id() + ".issuer");
        if (!ModelChecks.isIssuer(issuer)) {
            throw new ExecutionException("The issuer of the login '" + login.id() + "' is not an issuer identifier:"
                    + " https://, a host, an optional port and path, no query and no fragment");
        }
        return issuer;
    }

    /**
     * Checks, before any login runs, that the credential of each {@code oauth} login is bound to its issuer: the
     * operator binds a credential with {@code data.collector.credentials.<name>.issuers}. Nothing is sent before.
     * A dry run, which runs no login, checks nothing.
     *
     * @throws ExecutionException when a credential is not bound to the issuer of its login; the message names the
     *                            login and the credential, never the issuer, which may come from a setting
     */
    void requireBoundCredentials() {
        if (dry) {
            return;
        }
        Map<String, Object> variables = new LinkedHashMap<>(runVariables);
        for (Login login : logins.values()) {
            if (!(login instanceof OAuthLogin oauth)) {
                continue;
            }
            String issuer = issuer(oauth, variables);
            if (!credentials.bound(oauth.client().name(), issuer)) {
                throw new ExecutionException("The login '" + oauth.id() + "' is refused: its client "
                        + oauth.client().kind().written() + " '" + oauth.client().name() + "' is not bound to its"
                        + " issuer. The operator binds a credential to the issuers it may go to with "
                        + CredentialStore.CREDENTIALS_PREFIX + oauth.client().name() + CredentialStore.ISSUERS_SUFFIX);
            }
            if (oauth.refreshToken() != null && !credentials.bound(oauth.refreshToken(), issuer)) {
                throw new ExecutionException("The login '" + oauth.id() + "' is refused: its refresh token '"
                        + oauth.refreshToken() + "' is not bound to its issuer. The operator binds a credential to the"
                        + " issuers it may go to with " + CredentialStore.CREDENTIALS_PREFIX + oauth.refreshToken()
                        + CredentialStore.ISSUERS_SUFFIX);
            }
        }
    }

    /**
     * Holds, before any login runs, the refresh token of each login with the refresh token grant for the run, and
     * checks that the worker's secrets provider can write it: a run whose refresh token another running task of the
     * server uses is refused, and so is one whose provider cannot write (it writes back the version it holds, under
     * the lock of a renewal). Nothing is sent before. A dry run holds and checks nothing.
     *
     * @throws ExecutionException when another task uses a refresh token, or the provider cannot write it; the message
     *                            names the login and the refresh token, never a value
     */
    void holdRefreshTokens() {
        if (dry) {
            return;
        }
        for (Login login : logins.values()) {
            if (!(login instanceof OAuthLogin oauth) || oauth.refreshToken() == null) {
                continue;
            }
            String name = oauth.refreshToken();
            try {
                synchronized (held) {
                    held.add(renewals.hold(name));
                }
            } catch (IllegalStateException _) {
                throw new ExecutionException("The login '" + oauth.id() + "' is refused: another running task uses"
                        + " its refresh token '" + name + "'. A refresh token that rotates is renewed by one task at a"
                        + " time");
            }
            try (Renewals.Held _ = renewal(oauth.id(), name)) {
                credentials.requireWritable(name);
            } catch (EvaluationException e) {
                throw new ExecutionException("The login '" + oauth.id() + "' is refused: its refresh token '" + name
                        + "' must be written back when the issuer rotates it, and " + e.getMessage());
            }
        }
    }

    // the client of a login's own that offers its bundle in TLS, made once for the run
    private Client tlsClient(String id, Holder holder, String bundle) {
        if (holder.tls == null) {
            holder.tls = tlsClients.apply(bundle);
            if (holder.tls == null) {
                throw new ExecutionException("The certificate bundle '" + bundle + "' of the login '" + id
                        + "' is not loaded");
            }
        }
        return holder.tls;
    }

    /**
     * Closes what the logins of the run opened: the clients of {@code client tls}; and gives back the refresh tokens
     * the run held.
     */
    void close() {
        holders.values().forEach(holder -> {
            if (holder.tls != null) {
                holder.tls.close();
                holder.tls = null;
            }
        });
        synchronized (held) {
            held.forEach(Renewals.Held::close);
            held.clear();
        }
    }

    // an answer of the token endpoint that is not a token: a redirect, which dc does not follow, or an error. The
    // error code and the status are logged; its description only with every value the login sent masked out of it
    private static ExecutionException refused(String id, int status, byte[] body, Sent sent) {
        if (status < 400) {
            return new ExecutionException("The token endpoint of the login '" + id + "' answered " + status + ", a"
                    + " redirect, which dc does not follow");
        }
        String error = null;
        String description = null;
        try {
            JsonNode answer = JSON.readTree(body);
            if (answer != null && answer.isObject()) {
                error = text(answer, "error");
                description = text(answer, "error_description");
            }
        } catch (IOException _) {
            // not JSON: no code to tell
        }
        if (error != null && !OAUTH_ERROR.matcher(error).matches()) {
            error = "(not an OAuth error code)";
        }
        if (LOG.isWarnEnabled()) {
            LOG.warn("The token endpoint of the login '{}' refused it: {} {}{}", id, status,
                    error == null ? "(no error code)" : error,
                    description == null ? "" : ": " + sent.masked(description));
        }
        return new ExecutionException("The token endpoint of the login '" + id + "' refused it: " + status
                + (error == null ? "" : " " + error));
    }

    /**
     * A text with each of the values in it written as {@link Masking#MASK}, the longest first; a value shorter than
     * four characters is left, as it would mask what is not it. No value is copied: a secret among them stays in the
     * array it is in ({@code String.replace} would make a {@code String} of it).
     *
     * @param text   the text
     * @param values the values
     * @return the text, masked
     */
    static String masked(String text, List<? extends CharSequence> values) {
        String masked = text;
        List<? extends CharSequence> longestFirst = values.stream()
                .filter(value -> value != null && value.length() >= 4)
                .sorted(Comparator.comparingInt((CharSequence value) -> value.length()).reversed()).toList();
        for (CharSequence value : longestFirst) {
            masked = replaced(masked, value);
        }
        return masked;
    }

    // every occurrence of a value, from the left, written as the mask
    private static String replaced(String text, CharSequence value) {
        StringBuilder replaced = new StringBuilder();
        int copied = 0;
        int at = 0;
        while (at <= text.length() - value.length()) {
            if (CharSequence.compare(text.subSequence(at, at + value.length()), value) == 0) {
                replaced.append(text, copied, at).append(Masking.MASK);
                at += value.length();
                copied = at;
            } else {
                at++;
            }
        }
        return copied == 0 ? text : replaced.append(text, copied, text.length()).toString();
    }

    // application/x-www-form-urlencoded, each name and value encoded, as bytes; a resource is sent once for each line,
    // and a value that is null is the refresh token. The array is the caller's, who wipes it
    static byte[] formBytes(Map<String, String> form, CharSequence refresh) {
        try (WipedText text = new WipedText()) {
            form.forEach((name, value) -> {
                if (!text.view().isEmpty()) {
                    text.append('&');
                }
                int separator = name.indexOf(RESOURCE_SEPARATOR);
                FormEncoding.encode(separator < 0 ? name : name.substring(0, separator), text);
                text.append('=');
                FormEncoding.encode(value == null ? refresh : value, text);
            });
            return text.bytes(StandardCharsets.US_ASCII);
        }
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    /**
     * The endpoints of an issuer, from its metadata.
     *
     * @param token          the {@code token_endpoint}
     * @param mtlsToken      the {@code token_endpoint} of its {@code mtls_endpoint_aliases}, or {@code null}
     * @param algorithms     its {@code token_endpoint_auth_signing_alg_values_supported}, or {@code null} when it names
     *                       none
     * @param dpopAlgorithms its {@code dpop_signing_alg_values_supported}, or {@code null} when it names none
     * @param tlsBound       its {@code tls_client_certificate_bound_access_tokens}: whether it binds tokens to
     *                       certificates
     */
    record Endpoints(String token, String mtlsToken, List<String> algorithms, List<String> dpopAlgorithms,
                     boolean tlsBound) {
    }

    // RFC 8414's metadata of the issuer, else OpenID Connect's, which is read only when the first is not there (404 or
    // 410); a 5xx, a 429 or a failure to connect is tried again, as every request is, and anything else fails the
    // login. The issuer the metadata names must be the login's, and its endpoints https
    private static Endpoints endpoints(String id, String issuer, RequestSender sender, Holder holder, boolean fapi) {
        for (String url : metadata(issuer)) {
            Request get = new Request(id, List.of(), Method.GET, new Template("${" + URL + "}"), null, null, null,
                    Map.of(), null, null, ISSUER_ANSWERS, List.of());
            Fetched fetched;
            try {
                fetched = sender.sendForOAuth(get, () -> new RequestSender.OAuthAttempt(Map.of(URL, url), null),
                        null, null);
            } catch (RuntimeException e) {
                if (Thread.currentThread().isInterrupted()) {
                    throw e;
                }
                throw new ExecutionException("The metadata of the issuer of the login '" + id + "' could not be read",
                        e);
            }
            if (fapi) {
                requireTls(id, fetched);
            }
            clock(id, holder, fetched);
            int status = fetched.response().statusCode();
            if (status == 404 || status == 410) {
                continue;
            }
            if (status >= 300) {
                throw new ExecutionException("The metadata of the issuer of the login '" + id + "' could not be read: "
                        + status + (status < 400 ? ", a redirect, which dc does not follow" : ""));
            }
            JsonNode metadata = json(fetched.body(), "The metadata of the issuer of the login '" + id + "'");
            if (!issuer.equals(text(metadata, "issuer"))) {
                throw new ExecutionException("The metadata of the issuer of the login '" + id + "' names another"
                        + " issuer: it must name the login's exactly");
            }
            String token = https(id, text(metadata, "token_endpoint"), "token_endpoint");
            JsonNode aliases = metadata.get("mtls_endpoint_aliases");
            String mtls = aliases != null && aliases.isObject() && aliases.get("token_endpoint") != null
                    ? https(id, text(aliases, "token_endpoint"), "mtls_endpoint_aliases.token_endpoint") : null;
            JsonNode bound = metadata.get("tls_client_certificate_bound_access_tokens");
            return new Endpoints(token, mtls, texts(metadata.get("token_endpoint_auth_signing_alg_values_supported")),
                    texts(metadata.get("dpop_signing_alg_values_supported")), bound != null && bound.isBoolean()
                    && bound.asBoolean());
        }
        throw new ExecutionException("The issuer of the login '" + id + "' has no metadata: neither RFC 8414's nor"
                + " OpenID Connect's is there");
    }

    // the texts of an array of the metadata, or null when it has none
    private static List<String> texts(JsonNode offered) {
        if (offered == null || !offered.isArray()) {
            return null;
        }
        List<String> texts = new ArrayList<>();
        for (JsonNode text : offered) {
            if (text.isTextual()) {
                texts.add(text.asText());
            }
        }
        return List.copyOf(texts);
    }

    private static String https(String id, String endpoint, String field) {
        if (endpoint == null || !endpoint.startsWith("https://")) {
            throw new ExecutionException("The metadata of the issuer of the login '" + id + "' names no https "
                    + field);
        }
        return endpoint;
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
            case OAuthLogin oauth -> givenHeaders(oauth).forEach(name -> headers.put(name, List.of(Masking.MASK)));
            case JourneyLogin _ -> {
                // a login from a journey gives no header
            }
        }
        return new Session(0, unmodifiable(headers), Set.of(), null, null, null, null, null);
    }

    private static Map<String, List<String>> unmodifiable(Map<String, List<String>> headers) {
        Map<String, List<String>> copy = new LinkedHashMap<>();
        headers.forEach((name, values) -> copy.put(name, List.copyOf(values)));
        return Collections.unmodifiableMap(copy);
    }

    /**
     * What a login gave: its headers, filled in, until they expire; of a login with {@code bind dpop}, the key that
     * signs a new proof for every request; of a login by requests, the cookies its own responses set.
     *
     * @param generation  which run of the login gave it, from 1; 0 in a dry run
     * @param headers     the headers, by name
     * @param secrets     the names of the secrets the headers read ({@code secret 'name'}), which go with them: a
     *                    request sent with them is checked against the origins they are bound to
     * @param expires     when they expire, or {@code null} when they hold for the run
     * @param renews      when the login runs again before the next request that uses it, a margin before they expire,
     *                    or {@code null} when they hold for the run
     * @param dpop        the DPoP of the login, or {@code null} when its token is not bound with DPoP
     * @param ath         the hash of the access token a DPoP proof binds it with ({@link Dpop#ath}), or {@code null}
     *                    without DPoP
     * @param cookies     the cookies of the login, or {@code null} when it has none
     */
    record Session(long generation, Map<String, List<String>> headers, Set<String> secrets, Instant expires,
                   Instant renews, Dpop dpop, String ath, LoginCookies cookies) {

        /**
         * A session whose headers hold from the start of its login until they expire, renewed when less is left than a
         * tenth of that time or {@link #MARGIN}, whichever is less.
         *
         * @param generation  which run of the login gave it
         * @param headers     the headers
         * @param secrets     the secrets the headers read
         * @param started     when the login started
         * @param expires     when they expire, or {@code null}
         * @param dpop        the DPoP of the login, or {@code null}
         * @param ath         the hash of the access token a DPoP proof binds, or {@code null}
         * @param cookies     the cookies, or {@code null}
         * @return the session
         */
        static Session of(long generation, Map<String, List<String>> headers, Set<String> secrets, Instant started,
                          Instant expires, Dpop dpop, String ath, LoginCookies cookies) {
            if (expires == null) {
                return new Session(generation, headers, Set.copyOf(secrets), null, null, dpop, ath, cookies);
            }
            Duration life = Duration.between(started, expires);
            Duration tenth = life.isNegative() ? Duration.ZERO : life.dividedBy(10);
            return new Session(generation, headers, Set.copyOf(secrets), expires,
                    expires.minus(tenth.compareTo(MARGIN) < 0 ? tenth : MARGIN), dpop, ath, cookies);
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
         * The {@code Cookie} header of a request with the session.
         *
         * @param url the URL of the request
         * @return the header's value, or {@code null} when no cookie goes there
         */
        String cookie(String url) {
            return cookies == null ? null : cookies.header(url, Instant.now());
        }

        /**
         * A new DPoP proof for an attempt of a request with the session, bound to its access token.
         *
         * @param method the method
         * @param url    the URL
         * @return the proof
         */
        String proof(String method, String url) {
            return dpop.boundProof(method, url, ath);
        }

        /**
         * Shows the generation and the names of the headers, never their values, a proof or a cookie.
         *
         * @return the text
         */
        @Override
        public String toString() {
            return "Session[generation=" + generation + ", headers=" + headers.keySet() + ", expires=" + expires
                    + ", renews=" + renews + ", dpop=" + (dpop != null) + ", cookies=" + cookies + "]";
        }
    }

    // what the requests of an oauth login sent that is its own, which an error_description must not show: the values dc
    // made as texts, and the client secret and the refresh token, which stay in guarded memory until the login ends and
    // are read again only to mask a description
    private static final class Sent implements AutoCloseable {
        private final List<CharSequence> values = new ArrayList<>();
        private final List<Secret> guarded = new ArrayList<>();

        void add(String value) {
            values.add(value);
        }

        // a secret the login opened, which is closed with this
        Secret guard(Secret secret) {
            guarded.add(secret);
            return secret;
        }

        // the text with every value, and every secret as it is and as a form writes it, masked
        String masked(String text) {
            return masked(text, 0, new ArrayList<>(values));
        }

        // inside the callback of each secret from the next one: the secrets are read together, for the longest first
        private String masked(String text, int next, List<CharSequence> all) {
            if (next == guarded.size()) {
                return Logins.masked(text, all);
            }
            return guarded.get(next).withChars(chars -> {
                try (WipedText encoded = new WipedText()) {
                    FormEncoding.encode(CharBuffer.wrap(chars), encoded);
                    all.add(CharBuffer.wrap(chars));
                    all.add(encoded.view());
                    return masked(text, next + 1, all);
                }
            });
        }

        @Override
        public void close() {
            guarded.forEach(Secret::close);
        }
    }

    // the session of a login, its lock, its failure, and of an oauth login the endpoints of its issuer, read once,
    // the key of its client, its client of its own for client tls and its DPoP key, made once, and whether its
    // issuer's clock was warned of
    private static final class Holder {
        private final ReentrantLock lock = new ReentrantLock();
        private volatile Session session;
        private RuntimeException failure;
        private Endpoints endpoints;
        private SigningKey key;
        private Client tls;
        // guarded by holder.lock: made at the login's first run, which runs under it
        private Dpop dpop;
        // guarded by holder.lock: set by a run of the login, which runs under it
        private boolean clockWarned;
    }
}
