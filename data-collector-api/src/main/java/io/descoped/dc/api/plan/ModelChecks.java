package io.descoped.dc.api.plan;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.auth.Audience;
import io.descoped.dc.api.model.auth.ClientProof;
import io.descoped.dc.api.model.auth.JourneyLogin;
import io.descoped.dc.api.model.auth.LoginRequest;
import io.descoped.dc.api.model.auth.OAuthGrant;
import io.descoped.dc.api.model.auth.OAuthLogin;
import io.descoped.dc.api.model.auth.OAuthProfile;
import io.descoped.dc.api.model.auth.RequestLogin;
import io.descoped.dc.api.model.auth.TokenBinding;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.model.journey.Journey;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Checks whether the records of a model of a specification ({@link io.descoped.dc.api.model}) fit together, as far as
 * the model's structure alone decides it: no query is compiled and no call of a function is looked up.
 * <p>
 * Each finding is a {@link Diagnostic} with a code of {@link ModelCheckCodes}. It is an error when a specification
 * that has it cannot do what it says, and a warning when it is legal and probably a mistake:
 * <ul>
 *   <li>errors: the start is not one of the functions; a call names a function the specification does not have;
 *       functions call each other in a cycle; a request, a feed, a crawl or a request of a login names a login the
 *       specification does not have; logins use each other in a ring ({@code auth.cycle}); a login from a name that
 *       is not a journey ({@code auth.not-a-journey}); an {@code oauth} login whose issuer, written in full, is not
 *       an issuer identifier, with a claim dc sets itself or that has a line of its own, that binds its token to a
 *       certificate without the source's certificate being the bundle of its {@code client tls}, or under
 *       {@code profile fapi 2} with a grant, a client proof or no binding FAPI 2.0 does not allow, whose redirect
 *       URI, written in full, is not one dc can catch or has a query that names a parameter of the issuer's answer,
 *       or that goes through a name that is not a journey, or through a journey another login goes through or is
 *       from (codes {@code auth.*}); a function has more than one items step
 *       directly in it; an items step is inside items or each, directly or through calls; the next value of a feed
 *       has another name than its paging value; a call path reaches a store step outside any items step; json-items
 *       or xml-items is not the split of an items step directly in a request or a feed; a header has a name that is
 *       not a token of HTTP; a call misses a parameter of its function or gives one it does not take; the start
 *       function takes parameters; a name is used where it means something else ({@code key}, a setting of a
 *       task) or where the function already sees a value of that name; a URL starts with {@code /} and the
 *       specification has no source; a request signed by a signer of its own in a specification without a source; a
 *       URL that, as far as its text says, goes to an origin its login or its own signer is not for; an origin a login
 *       lists that is not one; a block of the source's limits that starts above its cap, has a status both busy and
 *       blocked, reads a status 2xx or 3xx as either, or 429 or 503 as busy; a {@code limits for} block that is not
 *       for an origin, is for the host of the source's URL or of another such block, or, as far as the text says, for
 *       an origin no request goes to (codes {@code limits.*}); the model is larger than the checks follow;</li>
 *   <li>warnings: no call path from the start function reaches a function, so it never runs; two headers of one
 *       request, or of the source, have names that differ only in upper and lower case.</li>
 * </ul>
 * An address is in the model's terms, as the places of a text name it: a function's id, then the index path of
 * the step through the {@code steps} of the function and of the items and each steps it is in; a part of a feed is
 * under its {@code start}, {@code next} or {@code stop}. A finding that depends on the call path (a cycle, a store
 * outside items, an items step inside items through a call) has the address from the start function, through each call
 * on the path; each other finding has the address in its function alone, and is found in every function, reached or
 * not. The field is the model record's component at fault, or {@code null} for the whole step. A finding about the
 * whole specification has no address. The parts of a login are addressed from the login
 * ({@link StepAddress#login(String)}), and the requests of a login by requests are checked as a request is: their login, their
 * headers, and where json-items and xml-items stand. A message names ids and names only, never the text of a template
 * or a query.
 * <p>
 * The checks are a pure function of the model and never throw for a model the records allow. They are bounded: a
 * cycle is reported once and not followed, a step that a call path reaches wrongly is reported once, at the first
 * call path that reaches it so, and the checks follow at most {@value #MAX_STEPS} steps along the call paths and
 * addresses at most {@value #MAX_DEPTH} segments deep; past either, the model is too large
 * ({@link ModelCheckCodes#TOO_LARGE}), and whether a function is reached is not reported.
 */
public final class ModelChecks {

    /**
     * The most steps the checks visit along the call paths: a function is followed at every place that calls it.
     */
    public static final int MAX_STEPS = 100_000;

    /**
     * The most segments the address of a step the checks visit may have: the functions on its call path and the
     * steps it is inside.
     */
    public static final int MAX_DEPTH = 1_000;

    // the settings of a task, which a task gives beside the parameters of the specification
    private static final Set<String> TASK_SETTINGS = Set.of("limit", "read-ahead", "debug", "previous");

    // a host of the loopback addresses of IPv4, 127.0.0.0/8
    private static final Pattern LOOPBACK = Pattern.compile("127\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}");
    // the parameters an issuer's answer adds to the redirect URI
    private static final Set<String> ANSWER_PARAMETERS = Set.of("state", "code", "iss", "error");

    static final String TOO_DEEP = "The checks follow addresses at most " + MAX_DEPTH
            + " segments deep, and the specification nests its steps or its calls deeper";

    private ModelChecks() {
    }

    /**
     * Checks a model.
     *
     * @param model the model
     * @return the errors and warnings, by address: the findings about the whole specification first; empty when the
     * records fit together
     * @throws NullPointerException if the model is {@code null}
     */
    public static List<Diagnostic> check(Specification model) {
        Objects.requireNonNull(model, "model");
        CheckFindings findings = new CheckFindings();
        Set<String> loginIds = model.logins().stream().map(Login::id).collect(Collectors.toSet());
        Map<String, List<String>> parameters = new LinkedHashMap<>();
        model.functions().values().forEach(function -> parameters.put(function.id(), function.parameters()));
        HostBinding hosts = new HostBinding(model, findings);
        FunctionShape shape = new FunctionShape(parameters, model.parameters().keySet(), model.source() != null,
                loginIds, hosts, findings);
        shape.headers(model.sourceHeaders(), null, "the source");
        LimitChecks.check(model, findings);
        parameterNames(model, findings);
        for (Login login : model.logins()) {
            switch (login) {
                case RequestLogin requests -> shape.check(requests);
                case OAuthLogin oauth -> {
                    oauth(oauth, model.certificate(), findings);
                    if (oauth.journey() != null && !inBrowser(model, oauth.journey())) {
                        findings.error(AuthCodes.NOT_A_JOURNEY, StepAddress.login(oauth.id()), "journey", "The"
                                + " login " + oauth.id() + " goes through " + oauth.journey() + ", which is not a"
                                + " journey in a browser of the specification: a person logs in in the browser of a"
                                + " journey");
                    }
                }
                case JourneyLogin journey when !inBrowser(model, journey.journey()) ->
                        findings.error(AuthCodes.NOT_A_JOURNEY, StepAddress.login(journey.id()), "journey", "The"
                                + " login " + journey.id() + " is from " + journey.journey() + ", which is not a"
                                + " journey in a browser of the specification: a login from a journey takes the"
                                + " cookies in its browser");
                case JourneyLogin _ -> {
                    // from a journey of the specification
                }
            }
        }
        journeysTaken(model.logins(), findings);
        loginCycles(model.logins(), findings);
        model.functions().values().forEach(shape::check);
        Function start = model.functions().get(model.start());
        if (start == null) {
            findings.error(ModelCheckCodes.NO_START_FUNCTION, null, "start",
                    "The specification starts at the function " + model.start() + ", which it does not have");
            return findings.sorted();
        }
        if (!start.parameters().isEmpty()) {
            findings.error(ModelCheckCodes.START_PARAMETERS, StepAddress.of(start.id()), "parameters",
                    "The start function " + start.id() + " takes parameters, and no call passes them: a"
                    + " value a task provides is a parameter of the specification");
        }
        Set<String> reached = new HashSet<>(CallPaths.follow(model.functions(), start, findings));
        if (start instanceof Journey) {
            // a crawl beside a journey, the start, runs once the journey has ended
            model.functions().values().stream().filter(Crawl.class::isInstance).map(Function::id)
                    .forEach(reached::add);
        }
        if (!findings.isTooLarge()) {
            for (String id : model.functions().keySet()) {
                if (!reached.contains(id)) {
                    findings.warning(ModelCheckCodes.UNREACHABLE_FUNCTION, StepAddress.of(id), null, "No call path"
                            + " from the start function " + start.id() + " reaches the function " + id
                            + ", so it never runs");
                }
            }
        }
        return findings.sorted();
    }

    // an oauth login: its issuer, when written in full, is an issuer identifier; a JWT bearer grant is signed, so its
    // client proof signs; only a JWT bearer grant has claims, and no claim is one dc sets or one with a line of its own;
    // bind tls has client tls and a source whose certificate is that bundle; audience token endpoint is of a login that
    // signs; and under fapi 2 its grant, its proof, its audience and its binding are those FAPI 2.0 allows
    private static void oauth(OAuthLogin login, String certificate, CheckFindings findings) {
        StepAddress at = StepAddress.login(login.id());
        if (login.binding() == TokenBinding.TLS && (login.client().kind() != ClientProof.Kind.TLS
                || !login.client().name().equals(certificate))) {
            findings.error(AuthCodes.TLS_BUNDLE, at, "binding", "The login " + login.id() + " binds its"
                    + " token to a certificate (bind tls): " + (login.client().kind() != ClientProof.Kind.TLS
                    ? "its client proves itself with " + login.client().kind().written() + ", and bind tls needs"
                    + " client tls" : "the source's certificate must be the bundle of its client tls, so that the"
                    + " resource server sees the certificate the token is bound to"));
        }
        if (login.profile() == OAuthProfile.FAPI_2) {
            fapi(login, at, findings);
        }
        if (login.audience() == Audience.TOKEN_ENDPOINT && !login.client().signs()) {
            findings.error(AuthCodes.AUDIENCE_UNSIGNED, at, "audience", "The login " + login.id() + " sets the"
                    + " audience of what it signs (audience token endpoint), and its client proves itself with "
                    + login.client().kind().written() + ", so it signs nothing: the line has no use");
        }
        if (login.grant() == OAuthGrant.JWT_BEARER && !login.client().signs()) {
            findings.error(AuthCodes.CLIENT_PROOF, at.part("client"), null, "The login " + login.id() + " has the"
                    + " JWT bearer grant, which is signed, and its client proves itself with "
                    + login.client().kind().written() + ": a JWT bearer grant needs client certificate or client"
                    + " key");
        }
        if (login.grant() != OAuthGrant.JWT_BEARER && !login.claims().isEmpty()) {
            findings.error(AuthCodes.CLAIM_NOT_HERE, at.part("claims").key(login.claims().keySet().iterator()
                    .next()), null, "The login " + login.id() + " has claim lines, and its grant is "
                    + login.grant().written() + ": only a JWT bearer grant takes claim lines");
        }
        if (login.redirect() instanceof Template(var text) && !text.contains("${")) {
            if (!isRedirect(text)) {
                findings.error(AuthCodes.NOT_A_REDIRECT, at, "redirect", "The redirect URI of the login "
                        + login.id() + " is not one dc can intercept in the browser: https://, or http:// to a loopback"
                        + " host, with a host and no fragment");
            } else if (namesAnswer(text)) {
                findings.error(AuthCodes.REDIRECT_QUERY, at, "redirect", "The redirect URI of the login "
                        + login.id() + " has a query that names state, code, iss or error, which the issuer's response"
                        + " adds to it: dc could not distinguish its own from the response's");
            }
        }
        if (login.issuer() instanceof Template(var text) && !text.contains("${") && !isIssuer(text)) {
            findings.error(AuthCodes.NOT_AN_ISSUER, at, "issuer", "The issuer of the login " + login.id() + " is not"
                    + " an issuer identifier: https://, a host, an optional port and path, with no query or fragment");
        }
        for (String claim : login.claims().keySet()) {
            if (AuthCodes.RESERVED_CLAIMS.contains(claim)) {
                findings.error(AuthCodes.RESERVED_CLAIM, at.part("claims").key(claim), null, "The login "
                        + login.id() + " has the claim " + claim + ", which "
                        + (claim.equals("scope") || claim.equals("resource") ? "has its own line, " + claim
                        : "dc sets itself in the grant it signs"));
            }
        }
    }

    // the checks of fapi 2 a text decides: the grant, the client's proof, the audience and the binding (an issuer written whole is
    // https for every login)
    private static void fapi(OAuthLogin login, StepAddress at, CheckFindings findings) {
        if (login.grant() == OAuthGrant.JWT_BEARER) {
            findings.error(AuthCodes.FAPI_GRANT, at, "grant", "The login " + login.id() + " is under profile fapi 2,"
                    + " which does not allow the grant " + login.grant().written() + ": client credentials, refresh"
                    + " token or authorization code");
        }
        if (login.client().kind() == ClientProof.Kind.SECRET) {
            findings.error(AuthCodes.FAPI_CLIENT_PROOF, at.part("client"), null, "The login " + login.id() + " is"
                    + " under profile fapi 2, and its client proves itself with a shared secret: FAPI 2.0 accepts"
                    + " client key, client certificate or client tls");
        }
        if (login.audience() == Audience.TOKEN_ENDPOINT) {
            findings.error(AuthCodes.AUDIENCE_FAPI, at, "audience", "The login " + login.id() + " is under profile"
                    + " fapi 2, and says audience token endpoint: FAPI 2.0 requires the issuer as the audience of what"
                    + " a client signs");
        }
        if (login.binding() == null) {
            findings.error(AuthCodes.FAPI_UNBOUND, at, "profile", "The login " + login.id() + " is under profile"
                    + " fapi 2, and its token is not bound: FAPI 2.0 needs bind dpop or bind tls");
        }
    }

    /**
     * Whether a text is an issuer identifier (RFC 8414): {@code https}, a host, an optional port and path, no query,
     * no fragment and no user information.
     *
     * @param text the text
     * @return {@code true} when it is one
     */
    public static boolean isIssuer(String text) {
        try {
            URI uri = new URI(text);
            return uri.getScheme() != null && "https".equals(uri.getScheme().toLowerCase(Locale.ROOT))
                    && uri.getHost() != null && uri.getRawQuery() == null && uri.getRawFragment() == null
                    && uri.getRawUserInfo() == null && Origin.of(text) != null;
        } catch (URISyntaxException _) {
            return false;
        }
    }

    /**
     * Whether a text is a redirect URI dc can catch in a journey's browser: {@code https}, or {@code http} to a
     * loopback host ({@code localhost}, an address of {@code 127.0.0.0/8}, {@code [::1]}; RFC 8252 7.3), with a host,
     * no fragment and no user information.
     *
     * @param text the text
     * @return {@code true} when it is one
     */
    public static boolean isRedirect(String text) {
        try {
            URI uri = new URI(text);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            boolean loopback = host.equals("localhost") || host.equals("[::1]") || LOOPBACK.matcher(host).matches();
            return (scheme.equals("https") || scheme.equals("http") && loopback) && !host.isEmpty()
                    && uri.getRawFragment() == null && uri.getRawUserInfo() == null && Origin.of(text) != null;
        } catch (URISyntaxException _) {
            return false;
        }
    }

    /**
     * Whether the query of a redirect URI names a parameter of the issuer's answer, which the answer adds to it:
     * {@code state}, {@code code}, {@code iss} or {@code error} (RFC 6749 4.1.2, RFC 9207).
     *
     * @param redirect a redirect URI ({@link #isRedirect(String)})
     * @return {@code true} when it names one
     */
    public static boolean namesAnswer(String redirect) {
        String query = URI.create(redirect).getRawQuery();
        if (query == null) {
            return false;
        }
        for (String pair : query.split("&", -1)) {
            int equals = pair.indexOf('=');
            String name = URLDecoder.decode(equals < 0 ? pair : pair.substring(0, equals), StandardCharsets.UTF_8);
            if (ANSWER_PARAMETERS.contains(name)) {
                return true;
            }
        }
        return false;
    }

    // a journey that a login of the authorization code grant goes through gives that login alone its session: no
    // other login goes through it or is from it; reported at each such login of the authorization code grant
    private static void journeysTaken(List<Login> logins, CheckFindings findings) {
        Map<String, Integer> named = new LinkedHashMap<>();
        for (Login login : logins) {
            String journey = journeyOf(login);
            if (journey != null) {
                named.merge(journey, 1, Integer::sum);
            }
        }
        for (Login login : logins) {
            if (login instanceof OAuthLogin oauth && oauth.journey() != null && named.get(oauth.journey()) > 1) {
                findings.error(AuthCodes.JOURNEY_TAKEN, StepAddress.login(oauth.id()), "journey", "The login "
                        + oauth.id() + " goes through the journey " + oauth.journey() + ", which another login goes"
                        + " through or is from: the journey's browser ends at the issuer's redirect, and provides one"
                        + " login its session");
            }
        }
    }

    // whether a function of a model is a journey that walks in a browser
    private static boolean inBrowser(Specification model, String id) {
        return model.functions().get(id) instanceof Journey journey && journey.inBrowser() != null;
    }

    // the journey a login goes through or is from, or null
    private static String journeyOf(Login login) {
        return switch (login) {
            case OAuthLogin oauth -> oauth.journey();
            case JourneyLogin from -> from.journey();
            case RequestLogin _ -> null;
        };
    }

    // logins that use each other in a ring: each ring is reported once, at the first login of it in the text
    private static void loginCycles(List<Login> logins, CheckFindings findings) {
        Map<String, List<String>> uses = new LinkedHashMap<>();
        for (Login login : logins) {
            List<String> used = new ArrayList<>();
            if (login instanceof RequestLogin requests) {
                requests.requests().stream().map(LoginRequest::login).filter(Objects::nonNull).forEach(used::add);
            }
            uses.put(login.id(), used);
        }
        Set<String> reported = new HashSet<>();
        for (String id : uses.keySet()) {
            if (reported.contains(id)) {
                continue;
            }
            List<String> ring = ring(id, uses);
            if (!ring.isEmpty()) {
                reported.addAll(ring);
                findings.error(AuthCodes.CYCLE, StepAddress.login(id), null, "The logins " + String.join(", ", ring)
                        + " use each other in a cycle: a login may use another, never one that uses it");
            }
        }
    }

    // the logins of a ring through the login, in order from it, or none when no path from it comes back to it
    private static List<String> ring(String start, Map<String, List<String>> uses) {
        Map<String, String> before = new LinkedHashMap<>();
        List<String> pending = new ArrayList<>(List.of(start));
        Set<String> seen = new HashSet<>();
        while (!pending.isEmpty()) {
            String id = pending.removeFirst();
            for (String next : uses.getOrDefault(id, List.of())) {
                if (next.equals(start)) {
                    List<String> ring = new ArrayList<>();
                    for (String at = id; at != null; at = before.get(at)) {
                        ring.addFirst(at);
                    }
                    return ring;
                }
                if (uses.containsKey(next) && seen.add(next)) {
                    before.put(next, id);
                    pending.add(next);
                }
            }
        }
        return List.of();
    }

    // a parameter of the specification is not named key, the key of an item, nor as a setting of a task
    private static void parameterNames(Specification model, CheckFindings findings) {
        for (String name : model.parameters().keySet()) {
            if (FunctionShape.KEY.equals(name)) {
                findings.error(ModelCheckCodes.RESERVED_NAME, null, "parameters[" + name + "]", FunctionShape.keyTaken(
                        "the parameter " + name + " of the specification"));
            } else if (TASK_SETTINGS.contains(name)) {
                findings.error(ModelCheckCodes.RESERVED_NAME, null, "parameters[" + name + "]", "The parameter " + name
                        + " of the specification has the name of a setting of a task (limit, read-ahead, debug),"
                        + " which a task takes alongside the parameters");
            }
        }
    }
}
