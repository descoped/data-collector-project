package io.descoped.dc.dsl.auth;

import io.descoped.dc.dsl.api.ApiFeature;
import io.descoped.dc.dsl.api.ApiGrammar;
import io.descoped.dc.dsl.core.Features;
import io.descoped.dc.dsl.crawl.CrawlFeature;
import io.descoped.dc.dsl.journey.JourneyFeature;
import io.descoped.dc.dsl.language.Block;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.DiagnosticCode;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.SlotKind;
import io.descoped.dc.dsl.language.Version;
import io.descoped.dc.dsl.language.Word;

import java.util.ArrayList;
import java.util.List;

import static io.descoped.dc.dsl.language.Part.choice;
import static io.descoped.dc.dsl.language.Part.keyword;
import static io.descoped.dc.dsl.language.Part.opens;
import static io.descoped.dc.dsl.language.Part.option;
import static io.descoped.dc.dsl.language.Part.sign;
import static io.descoped.dc.dsl.language.Part.slot;
import static io.descoped.dc.dsl.language.WordBuilder.word;

/**
 * The feature {@code auth 1}: the logins, which give a request the credentials a source asks for, and the line of a
 * request that uses one. A login is one of three kinds: a login by requests, whose requests and headers the text
 * writes; {@code oauth}, a standard OAuth 2.0 login whose requests and header dc makes, its token bound to dc when the
 * text says so ({@code bind}), and under a profile it says ({@code profile fapi 2}), by a grant dc makes alone or by a
 * person's login in the browser of a journey ({@code grant authorization code through}); and a login {@code from} a
 * journey of {@code journey}, whose session is the cookies the journey's browser holds when its browser steps end. It
 * builds on {@code api}, {@code crawl} and {@code journey}: a request, a feed, a crawl and a request of a journey take
 * its {@code auth} line, and the blocks of a login by requests take {@code api}'s request words, which stay
 * {@code api}'s, so a text with such a login names {@code api} too.
 */
public final class AuthFeature {

    /**
     * The name of the feature.
     */
    public static final String NAME = "auth";

    /**
     * The version of the feature.
     */
    public static final Version VERSION = Version.of(1);

    /**
     * The word of a login, and of the line of a request that uses one.
     */
    public static final String AUTH = "auth";

    /**
     * The block of a login by requests.
     */
    public static final String LOGIN = "auth";

    /**
     * The block of a request of a login by requests.
     */
    public static final String LOGIN_REQUEST = "auth-request";

    /**
     * The word after the name of a login that makes it a standard OAuth 2.0 login, and the name of its block.
     */
    public static final String OAUTH = "oauth";

    /**
     * The keyword after the name of a login that makes it a login from a journey: <code>auth bank from login</code>.
     */
    public static final String FROM = "from";

    /**
     * The block of a login from a journey, which it has only when it lists origins.
     */
    public static final String FROM_JOURNEY = "auth-from";

    /**
     * The word of an origin a login lists: <code>for "https://files.example.no"</code>.
     */
    public static final String FOR = "for";

    /**
     * The word of the issuer of an {@code oauth} login.
     */
    public static final String ISSUER = "issuer";

    /**
     * The word of the client of an {@code oauth} login: <code>client id ...</code>, and how it proves itself,
     * <code>client certificate "..."</code>, <code>client key "..."</code>, <code>client secret "..."</code> or
     * <code>client tls "..."</code>.
     */
    public static final String CLIENT = "client";

    /**
     * The word of the grant of an {@code oauth} login: <code>grant jwt bearer</code>, <code>grant client
     * credentials</code> or <code>grant refresh token "name"</code>.
     */
    public static final String GRANT = "grant";

    /**
     * The keyword after <code>grant authorization code</code> before the name of the journey in whose browser a person
     * logs in.
     */
    public static final String THROUGH = "through";

    /**
     * The word of the redirect URI of an {@code oauth} login of the authorization code grant.
     */
    public static final String REDIRECT = "redirect";

    /**
     * The word of the authentication context class an {@code oauth} login of the authorization code grant asks for.
     */
    public static final String LEVEL = "level";

    /**
     * The word of the scope an {@code oauth} login asks for.
     */
    public static final String SCOPE = "scope";

    /**
     * The word of a resource indicator of an {@code oauth} login.
     */
    public static final String RESOURCE = "resource";

    /**
     * The word of a further claim of a JWT bearer grant.
     */
    public static final String CLAIM = "claim";

    /**
     * The word of the audience of what an {@code oauth} login signs: <code>audience token endpoint</code>.
     */
    public static final String AUDIENCE = "audience";

    /**
     * The first word after {@code audience}.
     */
    public static final String TOKEN = "token";

    /**
     * The second word after {@code audience}.
     */
    public static final String ENDPOINT = "endpoint";

    /**
     * The word of how the token of an {@code oauth} login is bound: <code>bind dpop</code> or <code>bind tls</code>.
     */
    public static final String BIND = "bind";

    /**
     * The word after {@code bind} of DPoP (RFC 9449).
     */
    public static final String DPOP = "dpop";

    /**
     * The word after {@code bind} of certificate-bound tokens (RFC 8705).
     */
    public static final String TLS = "tls";

    /**
     * The word of the profile an {@code oauth} login meets: <code>profile fapi 2</code>.
     */
    public static final String PROFILE = "profile";

    /**
     * The name of the profile FAPI, after {@code profile}.
     */
    public static final String FAPI = "fapi";

    /**
     * The version of FAPI dc has, after {@code fapi}.
     */
    public static final long FAPI_VERSION = 2;

    /**
     * The word of how long the session of a login by requests holds.
     */
    public static final String EXPIRES = "expires";

    /**
     * The kind of slot of a connector's word that names a login: a connector with one builds on {@code auth}.
     */
    public static final String LOGIN_SLOT = "login";

    // the codes of auth, as data-collector-api names them: this module depends on nothing but the JDK
    private static final String MISSING_LINE = "auth.missing-line";
    private static final String CLIENT_PROOF = "auth.client-proof";
    private static final String DUPLICATE_CLAIM = "auth.duplicate-claim";
    private static final String RESERVED_CLAIM = "auth.reserved-claim";
    private static final String CLAIM_NOT_HERE = "auth.claim-not-here";
    private static final String NOT_AN_ISSUER = "auth.not-an-issuer";
    private static final String TLS_BUNDLE = "auth.tls-bundle";
    private static final String FAPI_GRANT = "auth.fapi-grant";
    private static final String FAPI_CLIENT_PROOF = "auth.fapi-client-proof";
    private static final String FAPI_UNBOUND = "auth.fapi-unbound";
    private static final String AUDIENCE_FAPI = "auth.audience-fapi";
    private static final String AUDIENCE_UNSIGNED = "auth.audience-unsigned";
    private static final String CYCLE = "auth.cycle";
    private static final String NOT_A_JOURNEY = "auth.not-a-journey";
    private static final String NOT_FOR_GRANT = "auth.not-for-grant";
    private static final String NOT_A_REDIRECT = "auth.not-a-redirect";
    private static final String REDIRECT_QUERY = "auth.redirect-query";
    private static final String JOURNEY_TAKEN = "auth.journey-taken";
    private static final String VALUE = "value";
    private static final String NAME_SLOT = "name";
    private static final String QUERY_SLOT = "query";
    private static final String REQUEST_LINE = "request line";
    private static final String LOGIN_LINE = "login line";
    private static final String LOGIN_ORIGIN = "login origin";
    private static final String OAUTH_LINE = "oauth line";
    private static final String A_BUNDLE = "the name of a certificate bundle; plain text";
    private static final String AN_ORIGIN = "an origin, http:// or https://, a host and an optional port, which the"
            + " parameters fill in";
    private static final String ORIGIN_MEANING = "An origin beside the source's that the login's session may go to;"
            + " a request that names the login and goes to any other origin fails before it is sent.";

    /**
     * The feature.
     */
    public static final Feature FEATURE = feature();

    // the grammar and the printing are package-private: the module's code gets them through the core's seam
    static {
        Features.install(NAME, (parser, handles) -> {
            AuthGrammar grammar = new AuthGrammar(parser, (ApiGrammar) handles.get(ApiFeature.NAME));
            return new Features.Built(grammar, grammar);
        }, new AuthPrinting());
    }

    /**
     * The {@code auth} line where a connector's function block takes it: the login of the connector's requests,
     * which dc applies.
     *
     * @param in    the block of the connector's function, named as the connector
     * @param order the section of the block it stands in
     * @return the word as the connector takes it
     */
    public static Feature.Taken loginOf(String in, int order) {
        return new Feature.Taken(NAME, word(AUTH, in, "login", order).once()
                .follows(slot(NAME_SLOT, "the name of a login"))
                .means("The login whose session every request of the connector sends, but one its words send with"
                        + " another login of the block, where it goes to the origin of the source's URL or to one the"
                        + " login lists.")
                .codes("check.unknown-auth", "check.not-for-host").build());
    }

    private AuthFeature() {
    }

    private static Feature feature() {
        List<Word> words = new ArrayList<>();
        words.add(word(AUTH, CoreFeature.SPECIFICATION, "header", 1)
                .follows(slot(NAME_SLOT, "the name of the login"), choice(List.of(List.of(opens(LOGIN)),
                        List.of(keyword(OAUTH), opens(OAUTH)),
                        List.of(keyword(FROM), slot(NAME_SLOT, "the id of a journey"),
                                option(opens(FROM_JOURNEY))))))
                .means("A login: by requests, a block of the requests that get a token and the headers the token"
                        + " gives, with the cookies its own responses set; oauth, a standard OAuth 2.0 login whose"
                        + " token dc gets and sends as Authorization: Bearer, or as DPoP with a new proof for each"
                        + " request, by a grant dc makes alone or by a person's login in a journey's browser; or from"
                        + " a journey, whose session is the cookies the journey's browser holds"
                        + " when its browser steps end, read once and kept as a login by requests keeps its own. Its"
                        + " session goes only to the origin of the source's URL and to those the login lists.")
                .codes("model.duplicate-auth", NOT_A_JOURNEY).build());
        for (String in : List.of(ApiFeature.REQUEST, ApiFeature.FEED)) {
            words.add(word(AUTH, in, REQUEST_LINE, 0).once()
                    .follows(slot(NAME_SLOT, "the name of a login"))
                    .means("The login whose session the request sends; the request goes to the origin of the source's"
                            + " URL or to one the login lists.")
                    .codes("check.unknown-auth", "check.not-for-host").build());
        }
        words.add(word(AUTH, JourneyFeature.JOURNEY_REQUEST, REQUEST_LINE, 0).once()
                .follows(slot(NAME_SLOT, "the name of a login"))
                .means("The login whose session this request of a journey sends; the request goes to the origin of"
                        + " the source's URL or to one the login lists.")
                .codes("check.unknown-auth", "check.not-for-host").build());
        words.add(word(AUTH, CrawlFeature.CRAWL, "login", 0).once()
                .follows(slot(NAME_SLOT, "the name of a login"))
                .means("The login whose session every request of the crawl sends, robots.txt and sitemaps too, where it"
                        + " goes to the origin of the source's URL or to one the login lists.")
                .codes("check.unknown-auth", "check.not-for-host").build());
        // a login by requests and its requests
        words.add(word(FOR, LOGIN, LOGIN_ORIGIN, 2)
                .follows(slot(VALUE, AN_ORIGIN))
                .means(ORIGIN_MEANING)
                .codes("check.not-an-origin").build());
        words.add(word(AUTH, LOGIN_REQUEST, REQUEST_LINE, 0).once()
                .follows(slot(NAME_SLOT, "the name of another login"))
                .means("The login whose session this request of a login sends: a login may use another, never one that"
                        + " uses it; the request goes to the origin of the source's URL or to one that login lists.")
                .codes("check.unknown-auth", "check.not-for-host", CYCLE).build());
        words.add(word(EXPIRES, LOGIN_REQUEST, LOGIN_LINE, 1).once()
                .follows(keyword("after"), slot(QUERY_SLOT, "how many seconds the headers hold"),
                        keyword("seconds"))
                .means("How long the login's headers hold, read from the response; dc renews them a little before"
                        + " that, and the login runs again.")
                .build());
        // an oauth login
        words.add(word(ISSUER, OAUTH, OAUTH_LINE, 0).required().once()
                .follows(slot(VALUE, "the issuer identifier: https://, a host, an optional port and path, no query"
                        + " and no fragment"))
                .means("The authorization server: dc reads its metadata (RFC 8414, else OpenID Connect discovery),"
                        + " requires the metadata's issuer to be this one exactly, and takes the token endpoint from"
                        + " it.")
                .codes(NOT_AN_ISSUER).build());
        words.add(word(CLIENT, OAUTH, OAUTH_LINE, 0)
                .follows(choice(List.of(List.of(keyword("id"), slot(VALUE, "the client id; not secret")),
                        List.of(keyword("certificate"), slot("string", A_BUNDLE)),
                        List.of(keyword("key"), slot("string", "the name of a private key in the worker's secrets"
                                + " provider, a JWK or PKCS#8; plain text")),
                        List.of(keyword("secret"), slot("string", "the name of a shared secret in the worker's"
                                + " secrets provider; plain text")),
                        List.of(keyword("tls"), slot("string", A_BUNDLE)))))
                .means("The client: its id, once and required, and how it proves itself, once: certificate, the"
                        + " bundle whose key signs and whose certificates go with what it signs (x5c), with the SHA-256"
                        + " thumbprint of its certificate (x5t#S256); key, a private"
                        + " key that signs, its key id with what it signs (kid); secret, a shared secret, sent as"
                        + " HTTP Basic to the token endpoint only; tls, mutual TLS with the bundle at the issuer's"
                        + " endpoints. The operator binds each credential to the issuers it may go to.")
                .codes(MISSING_LINE, CLIENT_PROOF).build());
        words.add(word(GRANT, OAUTH, OAUTH_LINE, 1).required().once()
                .follows(choice(List.of(List.of(keyword("jwt"), keyword("bearer")),
                        List.of(keyword("client"), keyword("credentials")),
                        List.of(keyword("refresh"), keyword("token"), slot("string", "the name of the secret that"
                                + " holds the refresh token in the worker's secrets provider, which must be able to"
                                + " write; plain text")),
                        List.of(keyword("authorization"), keyword("code"), keyword(THROUGH), slot(NAME_SLOT,
                                "the id of the journey in whose browser a person logs in")))))
                .means("How the login gets its token: jwt bearer, the JWT bearer grant of RFC 7523, a JWT dc signs"
                        + " with the client's key or certificate and posts as the grant, with only iss (the client"
                        + " id), aud (the issuer, or the token endpoint with audience token endpoint), iat, exp (60"
                        + " seconds after), jti, scope, resource and the claim lines; or client credentials, the grant"
                        + " of RFC 6749 4.4, the client proving itself with its client line: a signed assertion"
                        + " (private_key_jwt, with the client id beside it) for key and certificate, HTTP Basic"
                        + " for secret, mutual TLS for tls; or refresh token, the grant of RFC 6749 6 with the refresh"
                        + " token the worker's secrets provider holds under the name, the client proving itself as for"
                        + " client credentials, and a refresh token the issuer rotates written back before the new"
                        + " access token is used; or authorization code, the grant of RFC 6749 4.1 with a pushed"
                        + " authorization request (RFC 9126) and PKCE (RFC 7636): a person logs in at the issuer in the"
                        + " browser of the journey, dc catches the issuer's redirect there before it leaves the"
                        + " browser, checks its state and iss (RFC 9207), exchanges the code, the client proving itself"
                        + " as for client credentials, and checks the ID token; it is never run again in a run, and a"
                        + " refresh token it gives is held in guarded memory for the run alone.")
                .codes(CLIENT_PROOF, FAPI_GRANT, NOT_A_JOURNEY, JOURNEY_TAKEN).build());
        words.add(word(AUDIENCE, OAUTH, OAUTH_LINE, 1).once()
                .follows(keyword(TOKEN), keyword(ENDPOINT))
                .means("The audience (aud) of what the login signs, its client assertion and its JWT bearer grant, is"
                        + " the token endpoint of the issuer's metadata, as RFC 7523 3 has it, in place of the"
                        + " issuer, as RFC 7523bis and FAPI 2.0 have it; a client assertion is then of typ JWT, in"
                        + " place of client-authentication+jwt. For an issuer that reads that audience alone: no"
                        + " metadata says which one an issuer reads.")
                .codes(AUDIENCE_UNSIGNED, AUDIENCE_FAPI).build());
        words.add(word(REDIRECT, OAUTH, OAUTH_LINE, 2).once()
                .follows(slot(VALUE, "the redirect URI the client is registered with: https://, or http:// to a"
                        + " loopback host, no fragment, and no state, code, iss or error in its query; not secret"))
                .means("The client's redirect URI, of the authorization code grant alone, which it requires: the"
                        + " issuer sends the person's browser there with the code, and dc catches that navigation in"
                        + " the journey's browser before it leaves it; dc serves nothing there.")
                .codes(NOT_FOR_GRANT, NOT_A_REDIRECT, REDIRECT_QUERY).build());
        words.add(word(SCOPE, OAUTH, OAUTH_LINE, 2).once()
                .follows(slot(VALUE, "the scope, its values separated by spaces"))
                .means("The scope the login asks for: in a JWT bearer grant its scope claim, in the other grants its"
                        + " scope parameter; with openid, an authorization code grant requires an ID token.").build());
        words.add(word(LEVEL, OAUTH, OAUTH_LINE, 2).once()
                .follows(slot(VALUE, "the authentication context class, such as idporten-loa-high; not secret"))
                .means("The level of the person's login, of the authorization code grant alone: dc asks for it"
                        + " (acr_values) and requires it in the ID token (acr), exactly.")
                .codes(NOT_FOR_GRANT).build());
        words.add(word(RESOURCE, OAUTH, OAUTH_LINE, 2)
                .follows(slot(VALUE, "a resource indicator, an absolute URL"))
                .means("A resource the token is for (RFC 8707): in a JWT bearer grant its resource claim, in a"
                        + " client credentials grant a resource parameter.").build());
        words.add(word(CLAIM, OAUTH, OAUTH_LINE, 2)
                .follows(slot("data-name", "the name of the claim"), sign("="), slot(VALUE, "its value"))
                .means("A further claim of a JWT bearer grant, such as consumer_org; never one dc sets, nor scope or"
                        + " resource.")
                .codes(DUPLICATE_CLAIM, RESERVED_CLAIM, CLAIM_NOT_HERE).build());
        words.add(word(BIND, OAUTH, OAUTH_LINE, 3).once()
                .follows(choice(List.of(keyword(DPOP)), List.of(keyword(TLS))))
                .means("Binds the token to dc, so that it is of no use to whoever takes it: dpop, DPoP (RFC 9449),"
                        + " a key dc makes in memory for the run that signs a new proof for every request and every"
                        + " attempt, the token sent as Authorization: DPoP; tls, certificate-bound tokens (RFC 8705),"
                        + " bound to the certificate of client tls, which the source's certificate offers at the"
                        + " resource server too.")
                .codes(TLS_BUNDLE, FAPI_UNBOUND).build());
        words.add(word(PROFILE, OAUTH, OAUTH_LINE, 3).once()
                .follows(keyword(FAPI), slot("number", "the version of FAPI: 2"))
                .means("The login must meet the FAPI 2.0 Security Profile: the grant client credentials, refresh"
                        + " token or authorization code (whose issuer must offer PAR, PKCE with S256 and the iss of"
                        + " RFC 9207), the client proving itself with a key, a certificate or mutual TLS, a bound"
                        + " token, and only PS256, ES256 or EdDSA, for what dc signs and for an ID token; dc checks"
                        + " the text before the run, the issuer's metadata and the key at its start, and every"
                        + " answer.")
                .codes(FAPI_GRANT, FAPI_CLIENT_PROOF, FAPI_UNBOUND).build());
        words.add(word(FOR, OAUTH, LOGIN_ORIGIN, 4)
                .follows(slot(VALUE, AN_ORIGIN))
                .means(ORIGIN_MEANING)
                .codes("check.not-an-origin").build());
        // a login from a journey
        words.add(word(FOR, FROM_JOURNEY, LOGIN_ORIGIN, 0)
                .follows(slot(VALUE, AN_ORIGIN))
                .means("An origin beside the source's whose cookies of the journey's session the login takes and"
                        + " that its session may go to; a request that names the login and goes to any other origin"
                        + " fails before it is sent.")
                .codes("check.not-an-origin").build());
        return new Feature(NAME, VERSION, Feature.Kind.DOMAIN, "Logins",
                "The logins: what gives a request the credentials a source asks for, by requests the text writes,"
                        + " by a standard OAuth 2.0 grant dc makes, or from the session a journey ends with, and the"
                        + " line of a request, a feed or a crawl that uses one.",
                List.of(ApiFeature.NAME, CrawlFeature.NAME, JourneyFeature.NAME), null, blocks(),
                List.of(new SlotKind(LOGIN_SLOT,
                        "The name of a login the specification declares, in a word of a connector that says what the"
                        + " login is for: the connector's requests for that send its session, where it goes to the"
                        + " origin of the source's URL or to one the login lists.")), words, takes(), List.of(),
                List.of(), List.of(), List.of(), codes());
    }

    // api's request words in the blocks of a login by requests: a request of the login, its headers, its lines, and
    // the values it reads
    private static List<Feature.Taken> takes() {
        List<Word> taken = new ArrayList<>();
        for (String method : ApiFeature.METHODS) {
            taken.add(word(method, LOGIN, ApiFeature.REQUEST, 0)
                    .follows(slot(VALUE, "the URL; one that starts with / is relative to the source's"),
                            opens(LOGIN_REQUEST))
                    .means("A request of the login, sent in order with the others; it has no name.").build());
        }
        taken.add(word("header", LOGIN, "login header", 1).required()
                .follows(slot("data-name", "the name of the header"), sign("="), slot(VALUE, "its value, which"
                        + " reads the values of the login's requests"))
                .means("A header the login gives every request that names it.")
                .codes("check.header-name", "check.header-case").build());
        taken.addAll(ApiFeature.loginRequestLines(LOGIN_REQUEST));
        taken.add(word("next", LOGIN_REQUEST, LOGIN_LINE, 1)
                .follows(slot(NAME_SLOT, "the name of the value"), sign("="), slot(QUERY_SLOT, "the value, read"
                        + " from the response"), option(choice(List.of(sign("+")), List.of(sign("-"))),
                        slot("number", "a whole number of 0 or more")))
                .means("A value of the login, read from the response of its request; the requests after it and"
                        + " the login's headers see it.")
                .codes("model.duplicate-next").build());
        return taken.stream().map(word -> new Feature.Taken(ApiFeature.NAME, word)).toList();
    }

    private static List<Block> blocks() {
        return List.of(
                new Block(LOGIN, "the login", "A login by requests: its requests, at least one, then the headers it"
                        + " gives, then the origins beside the source's that those headers may go to.",
                        List.of("the requests", "the headers", "the origins"), ApiFeature.REQUEST, List.of()),
                new Block(LOGIN_REQUEST, "the request of the login", "The lines of a request of a login, the login"
                        + " it uses among them, then the values it reads and when its headers expire.",
                        List.of("the request lines", "the next and expires lines"), null, List.of()),
                new Block(OAUTH, "the oauth login", "A standard OAuth 2.0 login: the issuer and the client, the"
                        + " grant and the audience of what it signs, what the grant asks for, how its token is bound"
                        + " and the profile it meets, then the origins beside the source's that its session may go"
                        + " to.", List.of("the issuer and the client", "the grant and the audience",
                        "what the grant asks for", "the binding and the profile",
                        "the origins"), null, List.of()),
                new Block(FROM_JOURNEY, "the login from a journey", "The origins beside the source's whose cookies"
                        + " of the journey's session the login takes, and that its session may go to.",
                        List.of("the origins"), null, List.of()));
    }

    private static List<DiagnosticCode> codes() {
        return List.of(
                new DiagnosticCode("model.duplicate-auth", "Two logins with the same name."),
                new DiagnosticCode("model.duplicate-next", "Two next lines of one login with the same name."),
                new DiagnosticCode("check.unknown-auth", "A request, or a request of a login, names a login the"
                        + " specification does not have."),
                new DiagnosticCode("check.not-for-host", "A request whose URL, as its text says, goes to an origin"
                        + " its login is not for."),
                new DiagnosticCode("check.not-an-origin", "An origin a login lists with for that is not one."),
                new DiagnosticCode(MISSING_LINE, "An oauth login without its client id, or with two."),
                new DiagnosticCode(CLIENT_PROOF, "An oauth login with no proof of its client (certificate, key,"
                        + " secret or tls), with two, or with one its grant cannot use: a JWT bearer grant is signed"
                        + " with a certificate or a key."),
                new DiagnosticCode(DUPLICATE_CLAIM, "Two claim lines of one login with the same"
                        + " name."),
                new DiagnosticCode(RESERVED_CLAIM, "A claim that dc sets itself (iss, aud, iat, exp,"
                        + " jti), or scope or resource, which have lines of their own."),
                new DiagnosticCode(CLAIM_NOT_HERE, "A claim line in a login whose grant is not jwt bearer: only a"
                        + " JWT bearer grant has claims of the text's."),
                new DiagnosticCode(NOT_AN_ISSUER, "An issuer, written in full, that is not https://, a"
                        + " host, an optional port and path, with no query and no fragment."),
                new DiagnosticCode(TLS_BUNDLE, "bind tls without client tls, or with a source whose certificate"
                        + " is not the bundle of client tls: the resource server would not see the certificate the"
                        + " token is bound to."),
                new DiagnosticCode(FAPI_GRANT, "A login under profile fapi 2 whose grant FAPI 2.0 does not allow:"
                        + " client credentials, refresh token or authorization code."),
                new DiagnosticCode(FAPI_CLIENT_PROOF, "A login under profile fapi 2 whose client proves itself"
                        + " with a shared secret: FAPI 2.0 takes client key, client certificate or client tls."),
                new DiagnosticCode(FAPI_UNBOUND, "A login under profile fapi 2 whose token is not bound: FAPI 2.0"
                        + " needs bind dpop or bind tls."),
                new DiagnosticCode(AUDIENCE_UNSIGNED, "audience token endpoint in a login that signs nothing: its"
                        + " client proves itself with client secret or client tls."),
                new DiagnosticCode(AUDIENCE_FAPI, "audience token endpoint in a login under profile fapi 2: FAPI 2.0"
                        + " takes the issuer as the audience of what a client signs."),
                new DiagnosticCode(CYCLE, "Logins that use each other in a ring."),
                new DiagnosticCode(NOT_A_JOURNEY, "A login from or through a name that is not a journey in a"
                        + " browser of the specification."),
                new DiagnosticCode(NOT_FOR_GRANT, "A redirect or level line in a login whose grant is not"
                        + " authorization code, or a login of the authorization code grant without its redirect."),
                new DiagnosticCode(NOT_A_REDIRECT, "A redirect URI, written in full, that dc cannot catch in the"
                        + " browser: not https://, or http:// to a loopback host, with a host and no fragment."),
                new DiagnosticCode(REDIRECT_QUERY, "A redirect URI, written in full, whose query names state, code,"
                        + " iss or error, which the issuer's answer adds to it: dc could not tell the client's own"
                        + " from the answer's."),
                new DiagnosticCode(JOURNEY_TAKEN, "A journey that a login of the authorization code grant goes"
                        + " through, and that another login goes through or is from: it gives one login its"
                        + " session."));
    }
}
