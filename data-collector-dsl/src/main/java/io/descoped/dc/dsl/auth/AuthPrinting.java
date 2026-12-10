package io.descoped.dc.dsl.auth;

import io.descoped.dc.dsl.api.ApiPrinting;
import io.descoped.dc.dsl.auth.Audience;
import io.descoped.dc.dsl.core.FeaturePrinting;
import io.descoped.dc.dsl.core.Line;
import io.descoped.dc.dsl.core.Printer;
import io.descoped.dc.dsl.syntax.Statement;
import io.descoped.dc.dsl.syntax.Value;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static io.descoped.dc.dsl.core.Line.EQUALS;
import static io.descoped.dc.dsl.core.Line.OPEN;
import static io.descoped.dc.dsl.core.Printer.required;

/**
 * The printing of the statements of {@code auth}: a login of either kind, the lines of an {@code oauth} login, the
 * {@code expires} line of a login's request, and the {@code auth} line of a request.
 */
// Public for BuiltIn, which composes the features, and not part of the API: its signatures take types of
// io.descoped.dc.dsl.core, which the module does not export.
@SuppressWarnings("exports")
public final class AuthPrinting implements FeaturePrinting {

    /** Prints the statements of {@code auth}. */
    public AuthPrinting() {
    }

    @Override
    public boolean print(Statement statement, Printer printer) {
        switch (statement) {
            case OAuth oauth -> {
                printer.open(oauth.trivia(), new Line().word("auth").name(oauth.name()).word("oauth").word(OPEN));
                printer.block(oauth.trivia(), oauth.lines(), oauth.close());
            }
            case AuthFrom from -> {
                Line line = new Line().word("auth").name(from.name()).word("from")
                        .name(required(from.journey(), "the journey of a login"));
                if (from.close() == null) {
                    printer.line(from.trivia(), line);
                } else {
                    printer.open(from.trivia(), line.word(OPEN));
                    printer.block(from.trivia(), from.origins(), from.close());
                }
            }
            case Auth auth -> {
                printer.open(auth.trivia(), new Line().word("auth").name(auth.name()).word(OPEN));
                List<Statement> statements = new ArrayList<>(auth.requests());
                statements.addAll(auth.headers());
                statements.addAll(auth.origins());
                printer.block(auth.trivia(), statements, auth.close());
            }
            case AuthRequest request -> authRequest(request, printer);
            case OAuthLine line -> oauthLine(line, printer);
            case Expires expires -> printer.line(expires.trivia(), ApiPrinting.query(new Line().word("expires")
                    .word("after"), expires.seconds()).word("seconds"));
            case RequestAuth auth -> printer.line(auth.trivia(), new Line().word("auth").name(auth.name()));
            default -> {
                return false;
            }
        }
        return true;
    }

    private static void authRequest(AuthRequest request, Printer printer) {
        Value url = required(request.url(), "the URL of a request");
        printer.open(request.trivia(), new Line().word(request.method().name().toLowerCase(Locale.ROOT)).value(url)
                .word(OPEN));
        List<Statement> statements = new ArrayList<>(request.lines());
        statements.addAll(request.steps());
        printer.block(request.trivia(), statements, request.close());
    }

    private static void oauthLine(OAuthLine line, Printer printer) {
        switch (line) {
            case Issuer issuer -> printer.line(issuer.trivia(), new Line().word("issuer")
                    .value(required(issuer.value(), "the issuer")));
            case ClientId client -> printer.line(client.trivia(), new Line().word("client").word("id")
                    .value(required(client.value(), "the client id")));
            case ClientProof client -> printer.line(client.trivia(), new Line().word("client")
                    .word(client.kind().word()).word(client.name().written()));
            case Grant grant -> {
                Line written = new Line().word("grant").word(grant.kind().words());
                if (grant.refreshToken() != null) {
                    written.word(grant.refreshToken().written());
                }
                if (grant.journey() != null) {
                    written.word("through").name(grant.journey());
                }
                printer.line(grant.trivia(), written);
            }
            case Redirect redirect -> printer.line(redirect.trivia(), new Line().word("redirect")
                    .value(required(redirect.value(), "the redirect URI")));
            case Level assurance -> printer.line(assurance.trivia(), new Line().word("level")
                    .value(required(assurance.value(), "the level")));
            case Audience audience -> printer.line(audience.trivia(), new Line().word("audience").word("token")
                    .word("endpoint"));
            case Bind bind -> printer.line(bind.trivia(), new Line().word("bind").word(bind.kind()));
            case Profile profile -> printer.line(profile.trivia(), new Line().word("profile").word(profile.name())
                    .word(Long.toString(profile.version())));
            case Scope scope -> printer.line(scope.trivia(), new Line().word("scope")
                    .value(required(scope.value(), "the scope")));
            case Resource resource -> printer.line(resource.trivia(), new Line().word("resource")
                    .value(required(resource.value(), "the resource")));
            case Claim claim -> printer.line(claim.trivia(), new Line().word("claim").name(claim.name()).word(EQUALS)
                    .value(claim.value()));
            case LoginOrigin origin -> printer.line(origin.trivia(), new Line().word("for")
                    .value(required(origin.origin(), "the origin")));
        }
    }
}
