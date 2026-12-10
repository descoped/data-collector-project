package io.descoped.dc.dsl.auth;

import io.descoped.dc.dsl.api.ApiFeature;
import io.descoped.dc.dsl.api.ApiGrammar;
import io.descoped.dc.dsl.api.HeaderLine;
import io.descoped.dc.dsl.api.Method;
import io.descoped.dc.dsl.api.Query;
import io.descoped.dc.dsl.core.Grammar;
import io.descoped.dc.dsl.core.Parser;
import io.descoped.dc.dsl.core.Parser.Failure;
import io.descoped.dc.dsl.core.Token;
import io.descoped.dc.dsl.core.Token.Kind;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.Word;
import io.descoped.dc.dsl.syntax.AuthStep;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.RequestLine;
import io.descoped.dc.dsl.syntax.Statement;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.Value;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The grammar of the feature {@code auth}: the parser of the core gives it each line whose word {@code auth} owns
 * ({@link AuthFeature}): a login, of either kind, the {@code auth} line of a request, a feed or a request of a login,
 * and the lines of a login that are {@code auth}'s own. The lines of a login by requests that are {@code api}'s words
 * (its requests, their lines, its headers) go to the grammar of {@code api}, which owns them.
 */
// Public for BuiltIn, which composes the features, and not part of the API: its signatures take types of
// io.descoped.dc.dsl.core, which the module does not export.
@SuppressWarnings("exports")
public final class AuthGrammar implements Grammar {

    /** How a message names the block of a request of a login. */
    public static final String THE_LOGIN_REQUEST = "the request of the login";

    private final Parser p;
    private final ApiGrammar api;
    // the blocks of logins by requests open around the parser: in one, a method word that a URL follows starts a request
    private int logins;

    /**
     * The grammar of auth for a parser.
     *
     * @param parser the parser it reads through
     * @param api    the grammar of api, whose lines the blocks of a login take
     */
    public AuthGrammar(Parser parser, ApiGrammar api) {
        this.p = parser;
        this.api = api;
    }

    /**
     * The words of api that the blocks of a login by requests take: a request of the login, which auth reads as its
     * own, and the lines of api that stand in the login and its requests.
     */
    @Override
    public boolean takes(Word word) {
        return (AuthFeature.LOGIN.equals(word.in()) || AuthFeature.LOGIN_REQUEST.equals(word.in()))
                && !AuthFeature.NAME.equals(p.language().owner(word).name());
    }

    /** The statement a word of auth starts, where it stands, or a word of api that its blocks take. */
    @Override
    public Statement statement(Word word) {
        if (takes(word)) {
            // in a login: a method word starts a request of the login, the header is api's; in a request of a login:
            // api's lines and its next
            return AuthFeature.LOGIN.equals(word.in()) && ApiFeature.METHODS.contains(word.word()) ? authRequest()
                    : api.statement(word);
        }
        return switch (word.in()) {
            case CoreFeature.SPECIFICATION -> login();
            case AuthFeature.FROM_JOURNEY -> loginOrigin();
            case AuthFeature.LOGIN, AuthFeature.OAUTH -> switch (word.word()) {
                case AuthFeature.FOR -> loginOrigin();
                case AuthFeature.ISSUER -> issuer();
                case AuthFeature.CLIENT -> client();
                case AuthFeature.GRANT -> grant();
                case AuthFeature.SCOPE -> scope();
                case AuthFeature.REDIRECT -> redirect();
                case AuthFeature.LEVEL -> level();
                case AuthFeature.RESOURCE -> resource();
                case AuthFeature.AUDIENCE -> audience();
                case AuthFeature.BIND -> bind();
                case AuthFeature.PROFILE -> profile();
                default -> claim();
            };
            case AuthFeature.LOGIN_REQUEST -> AuthFeature.EXPIRES.equals(word.word()) ? expires() : requestAuth();
            default -> requestAuth();
        };
    }

    /** In a login by requests, a method word that a value follows starts a request of the login, and closes the one
     * before. */
    @Override
    public boolean continues(Token token, String what) {
        if (logins == 0 || THE_LOGIN_REQUEST.equals(what) || !ApiFeature.METHODS.contains(token.text())) {
            return false;
        }
        Token second = p.peekSecond();
        return second.is(Kind.STRING) || second.is(Kind.NUMBER) || second.isWord(Parser.TRUE)
                || second.isWord(Parser.FALSE) || second.isWord(Parser.SETTING) || second.isWord(Parser.SECRET);
    }

    // a request of a login by requests: a method word that a URL follows, and the lines of a request
    private AuthRequest authRequest() {
        return p.statement((sink, first) -> {
            Method method = Method.valueOf(first.text().toUpperCase(Locale.ROOT));
            Value url = null;
            Token open;
            try {
                url = p.value(ApiGrammar.A_URL + " after '" + first.text() + "'");
                open = p.openBlock(Parser.TO_OPEN + "request");
            } catch (Failure failure) {
                open = p.skipToOpen(failure);
            }
            List<RequestLine> lines = new ArrayList<>();
            List<AuthStep> steps = new ArrayList<>();
            p.wordLines(open, first, AuthFeature.LOGIN_REQUEST, THE_LOGIN_REQUEST, line -> {
                switch (line) {
                    case RequestLine requestLine -> lines.add(requestLine);
                    case AuthStep step -> steps.add(step);
                    default -> throw new IllegalStateException("not a line of a request of a login: " + line);
                }
            });
            Leading close = p.closeBlock(sink);
            return new AuthRequest(p.span(first), sink.trivia(), method, url, lines, steps, close);
        });
    }

    // auth name { ... }, a login by requests, auth name oauth { ... }, or auth name from journey, with a block when it
    // lists origins
    private Statement login() {
        return p.statement((sink, first) -> {
            Name name = null;
            boolean oauth = false;
            Token open;
            if (p.is(Kind.WORD) && p.peekSecond().isWord(AuthFeature.FROM)) {
                name = p.name("the name of the login after 'auth'");
                p.advance();
                return fromJourney(sink, first, name);
            }
            try {
                name = p.name("the name of the login after 'auth'");
                if (p.isWord(AuthFeature.OAUTH)) {
                    p.advance();
                    oauth = true;
                }
                open = p.openBlock(oauth ? Parser.TO_OPEN + "oauth login" : "'oauth', 'from', or " + Parser.TO_OPEN
                        + "login");
            } catch (Failure failure) {
                open = p.skipToOpen(failure);
            }
            if (oauth) {
                List<OAuthLine> lines = new ArrayList<>();
                p.wordLines(open, first, AuthFeature.OAUTH, Parser.named("oauth login", name),
                        line -> lines.add((OAuthLine) line));
                Leading close = p.closeBlock(sink);
                return new OAuth(p.span(first), sink.trivia(), name, lines, close);
            }
            List<AuthRequest> requests = new ArrayList<>();
            List<HeaderLine> headers = new ArrayList<>();
            List<LoginOrigin> origins = new ArrayList<>();
            logins++;
            try {
                p.wordLines(open, first, AuthFeature.LOGIN, Parser.named("login", name), line -> {
                    switch (line) {
                        case AuthRequest request -> requests.add(request);
                        case HeaderLine header -> headers.add(header);
                        case LoginOrigin origin -> origins.add(origin);
                        default -> throw new IllegalStateException("not a line of a login: " + line);
                    }
                });
            } finally {
                logins--;
            }
            Leading close = p.closeBlock(sink);
            return new Auth(p.span(first), sink.trivia(), name, requests, headers, origins, close);
        });
    }

    // from journey, after the name of the login: the journey, and the block of its origins when it has one
    private AuthFrom fromJourney(Parser.Sink sink, Token first, Name name) {
        Name journey = p.name("the name of a journey after 'from'");
        if (!p.is(Kind.OPEN_BRACE)) {
            return new AuthFrom(p.span(first), sink.trivia(), name, journey, List.of(), null);
        }
        Token open = p.advance();
        List<LoginOrigin> origins = new ArrayList<>();
        p.wordLines(open, first, AuthFeature.FROM_JOURNEY, Parser.named("login", name),
                line -> origins.add((LoginOrigin) line));
        Leading close = p.closeBlock(sink);
        return new AuthFrom(p.span(first), sink.trivia(), name, journey, origins, close);
    }

    // for "https://other.example": an origin beside the source's that the login's session may go to
    private LoginOrigin loginOrigin() {
        return p.statement((sink, first) -> {
            Value origin = p.value("an origin (a string, setting '...', secret '...' or a call) after 'for'");
            return new LoginOrigin(p.span(first), sink.trivia(), origin);
        });
    }

    // the value is read before the span is taken, which ends at the last token read
    private Issuer issuer() {
        return p.statement((sink, first) -> {
            Value value = p.value(Parser.A_VALUE + " after 'issuer'");
            return new Issuer(p.span(first), sink.trivia(), value);
        });
    }

    // client id value, or how the client proves itself: client certificate "bundle", client key "name", client
    // secret "name" or client tls "bundle"
    private OAuthLine client() {
        return p.statement((sink, first) -> {
            if (p.isWord("id")) {
                p.advance();
                Value value = p.value(Parser.A_VALUE + " after 'id'");
                return new ClientId(p.span(first), sink.trivia(), value);
            }
            for (ProofKind kind : ProofKind.values()) {
                if (p.isWord(kind.word())) {
                    p.advance();
                    StringLiteral name = p.string((kind == ProofKind.CERTIFICATE || kind == ProofKind.TLS
                            ? "the name of a certificate bundle" : "the name of a secret") + " (a string) after '"
                            + kind.word() + "'");
                    return new ClientProof(p.span(first), sink.trivia(), kind, name);
                }
            }
            throw p.fail("'id', 'certificate', 'key', 'secret' or 'tls' after 'client'");
        });
    }

    // grant jwt bearer, grant client credentials, grant refresh token "name", or grant authorization code through
    // journey
    private Grant grant() {
        return p.statement((sink, first) -> {
            if (p.isWord("client")) {
                p.advance();
                p.expectWord("credentials", "after 'client'");
                return new Grant(p.span(first), sink.trivia(), GrantKind.CLIENT_CREDENTIALS, null, null);
            }
            if (p.isWord("refresh")) {
                p.advance();
                p.expectWord("token", "after 'refresh'");
                StringLiteral name = p.string("the name of the secret that holds the refresh token (a string) after"
                        + " 'token'");
                return new Grant(p.span(first), sink.trivia(), GrantKind.REFRESH_TOKEN, name, null);
            }
            if (p.isWord("authorization")) {
                p.advance();
                p.expectWord("code", "after 'authorization'");
                p.expectWord(AuthFeature.THROUGH, "after 'code'");
                Name journey = p.name("the name of a journey after '" + AuthFeature.THROUGH + "'");
                return new Grant(p.span(first), sink.trivia(), GrantKind.AUTHORIZATION_CODE, null, journey);
            }
            if (!p.isWord("jwt")) {
                throw p.fail("'jwt', 'client', 'refresh' or 'authorization' after 'grant'");
            }
            p.advance();
            p.expectWord("bearer", "after 'jwt'");
            return new Grant(p.span(first), sink.trivia(), GrantKind.JWT_BEARER, null, null);
        });
    }

    private Redirect redirect() {
        return p.statement((sink, first) -> {
            Value value = p.value(Parser.A_VALUE + " after 'redirect'");
            return new Redirect(p.span(first), sink.trivia(), value);
        });
    }

    private Level level() {
        return p.statement((sink, first) -> {
            Value value = p.value(Parser.A_VALUE + " after 'level'");
            return new Level(p.span(first), sink.trivia(), value);
        });
    }

    // audience token endpoint: the one audience a text writes, as the issuer is the default
    private Audience audience() {
        return p.statement((sink, first) -> {
            p.expectWord(AuthFeature.TOKEN, "after 'audience'");
            p.expectWord(AuthFeature.ENDPOINT, "after 'token'");
            return new Audience(p.span(first), sink.trivia());
        });
    }

    // bind dpop, or bind tls
    private Bind bind() {
        return p.statement((sink, first) -> {
            for (String kind : List.of(AuthFeature.DPOP, AuthFeature.TLS)) {
                if (p.isWord(kind)) {
                    p.advance();
                    return new Bind(p.span(first), sink.trivia(), kind);
                }
            }
            throw p.fail("'dpop' or 'tls' after 'bind'");
        });
    }

    // profile fapi 2: the one profile, at its one version
    private Profile profile() {
        return p.statement((sink, first) -> {
            p.expectWord(AuthFeature.FAPI, "after 'profile'");
            if (!p.is(Kind.NUMBER) || ((IntegerLiteral) p.peek().value()).value() != AuthFeature.FAPI_VERSION) {
                throw p.fail("2, the version of FAPI dc has, after 'fapi'");
            }
            p.advance();
            return new Profile(p.span(first), sink.trivia(), AuthFeature.FAPI, AuthFeature.FAPI_VERSION);
        });
    }

    private Scope scope() {
        return p.statement((sink, first) -> {
            Value value = p.value(Parser.A_VALUE + " after 'scope'");
            return new Scope(p.span(first), sink.trivia(), value);
        });
    }

    private Resource resource() {
        return p.statement((sink, first) -> {
            Value value = p.value(Parser.A_VALUE + " after 'resource'");
            return new Resource(p.span(first), sink.trivia(), value);
        });
    }

    private Claim claim() {
        return p.statement((sink, first) -> {
            Name name = p.stringOrName("the name of the claim (a name or a string) after 'claim'");
            p.expect(Kind.EQUALS, Parser.EQUALS_AFTER + "claim");
            Value value = p.value(Parser.A_VALUE + Parser.AFTER_EQUALS);
            return new Claim(p.span(first), sink.trivia(), name, value);
        });
    }

    private Expires expires() {
        return p.statement((sink, first) -> {
            p.expectWord("after", "after 'expires'");
            Query seconds = api.query("'after'");
            p.expectWord("seconds", "after the query of 'expires'");
            return new Expires(p.span(first), sink.trivia(), seconds);
        });
    }

    // auth name: the login whose session a request sends
    private RequestAuth requestAuth() {
        return p.statement((sink, first) -> {
            Name name = p.name("the name of a login after 'auth'");
            return new RequestAuth(p.span(first), sink.trivia(), name);
        });
    }
}
