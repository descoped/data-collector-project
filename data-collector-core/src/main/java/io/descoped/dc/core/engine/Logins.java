package io.descoped.dc.core.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.api.error.ExecutionException;
import io.descoped.dc.api.http.Client;
import io.descoped.dc.api.model.Accept;
import io.descoped.dc.api.model.ClientProof;
import io.descoped.dc.api.model.Form;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.LoginRequest;
import io.descoped.dc.api.model.Method;
import io.descoped.dc.api.model.Next;
import io.descoped.dc.api.model.OAuthLogin;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.RequestLogin;
import io.descoped.dc.api.model.StatusRange;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.plan.ModelChecks;
import io.descoped.dc.api.security.Masking;
import io.descoped.dc.api.signing.SigningKey;
import io.descoped.dc.core.credential.CredentialStore;
import io.descoped.dc.core.value.ValueText;
import io.descoped.dc.core.value.Values;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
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
    private static final String JWT_BEARER_GRANT = "urn:ietf:params:oauth:grant-type:jwt-bearer";
    private static final String CLIENT_ASSERTION = "urn:ietf:params:oauth:client-assertion-type:jwt-bearer";
    private static final String GRANT_TYPE = "grant_type";
    private static final String URL = "url";
    private static final String FORM = "form";
    private static final String BASIC = "basic";
    private static final String ASSERTION = "assertion";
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
    private final QueryRunner queries;
    private final Values values;
    private final GrantSigner signer;
    private final CredentialStore credentials;
    private final Function<String, Client> tlsClients;
    private final boolean dry;
    private volatile Map<String, Object> runVariables = Map.of();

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
     * @param dry         whether the run is a dry run, which runs no login
     */
    Logins(List<Login> logins, QueryRunner queries, Values values, GrantSigner signer, CredentialStore credentials,
           Function<String, Client> tlsClients, boolean dry) {
        logins.forEach(login -> {
            this.logins.put(login.id(), login);
            holders.put(login.id(), new Holder());
        });
        this.queries = queries;
        this.values = values;
        this.signer = signer;
        this.credentials = credentials;
        this.tlsClients = tlsClients;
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
        Set<String> secrets = new LinkedHashSet<>();
        login.headers().forEach((name, written) -> written.forEach(value -> headers
                .computeIfAbsent(name, _ -> new ArrayList<>())
                .add(values.fill(value, variables, "headers[" + name + "]", secrets::add))));
        return Session.of(generation, unmodifiable(headers), secrets, started, expires);
    }

    // an oauth login: the issuer's metadata, read once, then a token request to its token endpoint (its mTLS alias
    // for client tls), with the grant and the proof of the client
    private Session oauth(OAuthLogin login, Holder holder, RequestSender sender, long generation) {
        Map<String, Object> variables = new LinkedHashMap<>(runVariables);
        String id = login.id();
        String issuer = issuer(login, variables);
        if (holder.endpoints == null) {
            holder.endpoints = endpoints(id, issuer, sender);
        }
        Endpoints endpoints = holder.endpoints;
        ClientProof proof = login.client();
        // the secrets the client id reads; each attempt adds those of its form, and is checked before it is sent
        Set<String> clientSecrets = new LinkedHashSet<>();
        String clientId = values.fill(login.clientId(), variables, FIELD + id + ".clientId", clientSecrets::add);
        if (proof.signs() && holder.key == null) {
            holder.key = signer.key(id, proof);
        }
        String algorithm = proof.signs() ? GrantSigner.algorithm(id, holder.key, endpoints.algorithms()) : null;
        // what the requests send that is the login's own, which an error_description must not show
        List<String> masked = new ArrayList<>();
        Map<String, List<Value>> headers = proof.kind() == ClientProof.Kind.SECRET
                ? Map.of(AUTHORIZATION, List.of(new Template("${" + BASIC + "}"))) : Map.of();
        String url = proof.kind() == ClientProof.Kind.TLS && endpoints.mtlsToken() != null ? endpoints.mtlsToken()
                : endpoints.token();
        // made anew for each attempt: a grant or a client assertion is never sent twice
        Supplier<Map<String, Object>> attempt = () -> {
            Set<String> secrets = new LinkedHashSet<>(clientSecrets);
            Map<String, String> form = form(login, proof, issuer, clientId, variables, holder.key, algorithm,
                    secrets::add);
            credentials.requireBound(secrets, url);
            Map<String, Object> sent = new LinkedHashMap<>();
            sent.put(URL, url);
            sent.put(FORM, formText(form));
            form.values().forEach(value -> {
                masked.add(value);
                masked.add(encode(value));
            });
            if (proof.kind() == ClientProof.Kind.SECRET) {
                String secret = credentials.credential(proof.name());
                String basic = "Basic " + Base64.getEncoder().encodeToString((encode(clientId) + ":"
                        + encode(secret)).getBytes(StandardCharsets.UTF_8));
                masked.add(secret);
                masked.add(encode(secret));
                masked.add(basic);
                sent.put(BASIC, basic);
            }
            return sent;
        };
        Request token = new Request(id, List.of(), Method.POST, new Template("${" + URL + "}"), null, null, null,
                headers, new Form(new Template("${" + FORM + "}")), null, ISSUER_ANSWERS, List.of());
        Instant started = Instant.now();
        Fetched fetched = sender.sendForOAuth(token, attempt, proof.kind() == ClientProof.Kind.TLS
                ? tlsClient(id, holder, proof.name()) : null);
        int status = fetched.response().statusCode();
        if (status >= 300) {
            throw refused(id, status, fetched.body(), masked);
        }
        JsonNode answer = json(fetched.body(), "The answer of the token endpoint of the login '" + id + "'");
        String type = text(answer, "token_type");
        if (type == null || !type.toLowerCase(Locale.ROOT).equals("bearer")) {
            throw new ExecutionException("The token of the login '" + id + "' is not a bearer token");
        }
        String accessToken = text(answer, "access_token");
        if (accessToken == null || accessToken.isBlank()) {
            throw new ExecutionException("The answer of the token endpoint of the login '" + id + "' has no"
                    + " access_token");
        }
        JsonNode expiresIn = answer.get("expires_in");
        Instant expires = expiresIn == null || expiresIn.isNull() ? null
                : at(started, seconds(expiresIn.isValueNode() ? expiresIn.asText() : null, id));
        return Session.of(generation, Map.of(AUTHORIZATION, List.of("Bearer " + accessToken)), Set.of(), started,
                expires);
    }

    // the form of a token request: the grant, and the client's proof when it goes in the form
    private Map<String, String> form(OAuthLogin login, ClientProof proof, String issuer, String clientId,
                                     Map<String, Object> variables, SigningKey key, String algorithm,
                                     Consumer<String> read) {
        String id = login.id();
        Map<String, String> form = new LinkedHashMap<>();
        switch (login.grant()) {
            case JWT_BEARER -> {
                form.put(GRANT_TYPE, JWT_BEARER_GRANT);
                form.put(ASSERTION, signer.grant(login, issuer, variables, key, algorithm, read));
            }
            case CLIENT_CREDENTIALS -> {
                form.put(GRANT_TYPE, "client_credentials");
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
            if (login instanceof OAuthLogin oauth && !credentials.bound(oauth.client().name(), issuer(oauth,
                    variables))) {
                throw new ExecutionException("The login '" + oauth.id() + "' is refused: its client "
                        + oauth.client().kind().written() + " '" + oauth.client().name() + "' is not bound to its"
                        + " issuer. The operator binds a credential to the issuers it may go to with "
                        + CredentialStore.CREDENTIALS_PREFIX + oauth.client().name() + CredentialStore.ISSUERS_SUFFIX);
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
     * Closes what the logins of the run opened: the clients of {@code client tls}.
     */
    void close() {
        holders.values().forEach(holder -> {
            if (holder.tls != null) {
                holder.tls.close();
                holder.tls = null;
            }
        });
    }

    // an answer of the token endpoint that is not a token: a redirect, which dc does not follow, or an error. The
    // error code and the status are logged; its description only with every value the login sent masked out of it
    private static ExecutionException refused(String id, int status, byte[] body, List<String> masked) {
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
                    description == null ? "" : ": " + masked(description, masked));
        }
        return new ExecutionException("The token endpoint of the login '" + id + "' refused it: " + status
                + (error == null ? "" : " " + error));
    }

    /**
     * A text with each of the values in it written as {@link Masking#MASK}, the longest first; a value shorter than
     * four characters is left, as it would mask what is not it.
     *
     * @param text   the text
     * @param values the values
     * @return the text, masked
     */
    static String masked(String text, List<String> values) {
        String masked = text;
        List<String> longestFirst = values.stream().filter(value -> value != null && value.length() >= 4)
                .sorted(Comparator.comparingInt(String::length).reversed()).toList();
        for (String value : longestFirst) {
            masked = masked.replace(value, Masking.MASK);
        }
        return masked;
    }

    // application/x-www-form-urlencoded, each name and value encoded; a resource is sent once for each line
    private static String formText(Map<String, String> form) {
        StringBuilder text = new StringBuilder();
        form.forEach((name, value) -> {
            if (!text.isEmpty()) {
                text.append('&');
            }
            int separator = name.indexOf(RESOURCE_SEPARATOR);
            text.append(encode(separator < 0 ? name : name.substring(0, separator))).append('=')
                    .append(encode(value));
        });
        return text.toString();
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    /**
     * The endpoints of an issuer, from its metadata.
     *
     * @param token      the {@code token_endpoint}
     * @param mtlsToken  the {@code token_endpoint} of its {@code mtls_endpoint_aliases}, or {@code null}
     * @param algorithms its {@code token_endpoint_auth_signing_alg_values_supported}, or {@code null} when it names
     *                   none
     */
    record Endpoints(String token, String mtlsToken, List<String> algorithms) {
    }

    // RFC 8414's metadata of the issuer, else OpenID Connect's, which is read only when the first is not there (404 or
    // 410); a 5xx, a 429 or a failure to connect is tried again, as every request is, and anything else fails the
    // login. The issuer the metadata names must be the login's, and its endpoints https
    private static Endpoints endpoints(String id, String issuer, RequestSender sender) {
        for (String url : metadata(issuer)) {
            Request get = new Request(id, List.of(), Method.GET, new Template("${" + URL + "}"), null, null, null,
                    Map.of(), null, null, ISSUER_ANSWERS, List.of());
            Fetched fetched;
            try {
                fetched = sender.sendForOAuth(get, () -> Map.of(URL, url), null);
            } catch (RuntimeException e) {
                if (Thread.currentThread().isInterrupted()) {
                    throw e;
                }
                throw new ExecutionException("The metadata of the issuer of the login '" + id + "' could not be read",
                        e);
            }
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
            JsonNode offered = metadata.get("token_endpoint_auth_signing_alg_values_supported");
            List<String> algorithms = null;
            if (offered != null && offered.isArray()) {
                algorithms = new ArrayList<>();
                for (JsonNode algorithm : offered) {
                    if (algorithm.isTextual()) {
                        algorithms.add(algorithm.asText());
                    }
                }
            }
            return new Endpoints(token, mtls, algorithms == null ? null : List.copyOf(algorithms));
        }
        throw new ExecutionException("The issuer of the login '" + id + "' has no metadata: neither RFC 8414's nor"
                + " OpenID Connect's is there");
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
            case OAuthLogin _ -> headers.put(AUTHORIZATION, List.of(Masking.MASK));
        }
        return new Session(0, unmodifiable(headers), Set.of(), null, null);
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
     * @param secrets    the names of the secrets the headers read ({@code secret 'name'}), which go with them: a
     *                   request sent with them is checked against the origins they are bound to
     * @param expires    when they expire, or {@code null} when they hold for the run
     * @param renews     when the login runs again before the next request that uses it, a margin before they expire,
     *                   or {@code null} when they hold for the run
     */
    record Session(long generation, Map<String, List<String>> headers, Set<String> secrets, Instant expires,
                   Instant renews) {

        /**
         * A session whose headers hold from the start of its login until they expire, renewed when less is left than a
         * tenth of that time or {@link #MARGIN}, whichever is less.
         *
         * @param generation which run of the login gave it
         * @param headers    the headers
         * @param secrets    the secrets the headers read
         * @param started    when the login started
         * @param expires    when they expire, or {@code null}
         * @return the session
         */
        static Session of(long generation, Map<String, List<String>> headers, Set<String> secrets, Instant started,
                          Instant expires) {
            if (expires == null) {
                return new Session(generation, headers, Set.copyOf(secrets), null, null);
            }
            Duration life = Duration.between(started, expires);
            Duration tenth = life.dividedBy(10);
            return new Session(generation, headers, Set.copyOf(secrets), expires,
                    expires.minus(tenth.compareTo(MARGIN) < 0 ? tenth : MARGIN));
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

    // the session of a login, its lock, its failure, and of an oauth login the endpoints of its issuer, read once,
    // the key of its client and its client of its own for client tls, made once
    private static final class Holder {
        private final ReentrantLock lock = new ReentrantLock();
        private volatile Session session;
        private RuntimeException failure;
        private Endpoints endpoints;
        private SigningKey key;
        private Client tls;
    }
}
