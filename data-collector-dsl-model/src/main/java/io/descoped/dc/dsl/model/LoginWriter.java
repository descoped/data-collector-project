package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.FunctionCall;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.auth.Audience;
import io.descoped.dc.api.model.auth.JourneyLogin;
import io.descoped.dc.api.model.auth.LoginRequest;
import io.descoped.dc.api.model.auth.OAuthLogin;
import io.descoped.dc.api.model.auth.RequestLogin;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.language.AuthFeature;
import io.descoped.dc.dsl.syntax.Auth;
import io.descoped.dc.dsl.syntax.AuthFrom;
import io.descoped.dc.dsl.syntax.AuthRequest;
import io.descoped.dc.dsl.syntax.AuthStep;
import io.descoped.dc.dsl.syntax.Bind;
import io.descoped.dc.dsl.syntax.Claim;
import io.descoped.dc.dsl.syntax.ClientId;
import io.descoped.dc.dsl.syntax.ClientProof;
import io.descoped.dc.dsl.syntax.Expires;
import io.descoped.dc.dsl.syntax.Grant;
import io.descoped.dc.dsl.syntax.GrantKind;
import io.descoped.dc.dsl.syntax.Header;
import io.descoped.dc.dsl.syntax.HeaderLine;
import io.descoped.dc.dsl.syntax.Issuer;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Level;
import io.descoped.dc.dsl.syntax.LoginOrigin;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.OAuth;
import io.descoped.dc.dsl.syntax.OAuthLine;
import io.descoped.dc.dsl.syntax.Profile;
import io.descoped.dc.dsl.syntax.ProofKind;
import io.descoped.dc.dsl.syntax.Redirect;
import io.descoped.dc.dsl.syntax.Resource;
import io.descoped.dc.dsl.syntax.Scope;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One login, the mirror of {@link LoginReader} and {@link OAuthReader}. A login by requests has its requests in order,
 * each with its lines ({@link RequestLineWriter}), its <code>next</code> lines and its <code>expires</code> line, in
 * that order; then its headers, one line for each value; then its origins, one <code>for</code> line each. The names of
 * the
 * <code>next</code> lines of one login are its own, as the reader takes them. An <code>oauth</code> login has its
 * lines in the order of the fields of {@code OAuthLogin}: issuer, client id, client proof, grant (with the name of its
 * refresh token), scope, its resources, its claims, its binding, its profile and its origins.
 */
final class LoginWriter {

    private static final String NAME = "name";

    private final Printing printing;

    LoginWriter(Printing printing) {
        this.printing = printing;
    }

    Header login(Login login) {
        printing.uses(AuthFeature.NAME, () -> StepAddress.login(login.id()), "id");
        return switch (login) {
            case RequestLogin requests -> requests(requests);
            case OAuthLogin oauth -> oauth(oauth);
            case JourneyLogin journey -> fromJourney(journey);
        };
    }

    // a login from a journey: on one line, or with a block of its origins when it lists some
    private AuthFrom fromJourney(JourneyLogin login) {
        StepAddress at = StepAddress.login(login.id());
        List<LoginOrigin> origins = origins(login.origins(), at, Printing.named("login", login.id()));
        return new AuthFrom(Printing.NO_SPAN, Printing.NO_TRIVIA, printing.name(login.id(), at, "id", "the login"),
                printing.name(login.journey(), at, "journey", "the journey"), origins,
                origins.isEmpty() ? null : Leading.NONE);
    }

    private OAuth oauth(OAuthLogin login) {
        StepAddress at = StepAddress.login(login.id());
        String block = Printing.named("login", login.id());
        List<OAuthLine> lines = new ArrayList<>();
        lines.add(new Issuer(Printing.NO_SPAN, Printing.NO_TRIVIA, ValueWriter.value(printing, login.issuer(), at,
                "issuer", "the issuer of " + block)));
        lines.add(new ClientId(Printing.NO_SPAN, Printing.NO_TRIVIA, ValueWriter.value(printing, login.clientId(), at,
                "clientId", "the client id of " + block)));
        lines.add(new ClientProof(Printing.NO_SPAN, Printing.NO_TRIVIA, switch (login.client().kind()) {
            case CERTIFICATE -> ProofKind.CERTIFICATE;
            case KEY -> ProofKind.KEY;
            case SECRET -> ProofKind.SECRET;
            case TLS -> ProofKind.TLS;
        }, ValueWriter.plain(printing, login.client().name(), at, "client", "the client " + login.client().kind()
                .written() + " of " + block)));
        lines.add(new Grant(Printing.NO_SPAN, Printing.NO_TRIVIA, switch (login.grant()) {
            case JWT_BEARER -> GrantKind.JWT_BEARER;
            case CLIENT_CREDENTIALS -> GrantKind.CLIENT_CREDENTIALS;
            case REFRESH_TOKEN -> GrantKind.REFRESH_TOKEN;
            case AUTHORIZATION_CODE -> GrantKind.AUTHORIZATION_CODE;
        }, login.refreshToken() == null ? null : ValueWriter.plain(printing, login.refreshToken(), at,
                "refreshToken", "the refresh token of " + block), login.journey() == null ? null
                : printing.name(login.journey(), at, "journey", "the journey of " + block)));
        if (login.audience() == Audience.TOKEN_ENDPOINT) {
            lines.add(new io.descoped.dc.dsl.syntax.Audience(Printing.NO_SPAN, Printing.NO_TRIVIA));
        }
        if (login.redirect() != null) {
            lines.add(new Redirect(Printing.NO_SPAN, Printing.NO_TRIVIA, ValueWriter.value(printing,
                    login.redirect(), at, "redirect", "the redirect URI of " + block)));
        }
        if (login.scope() != null) {
            lines.add(new Scope(Printing.NO_SPAN, Printing.NO_TRIVIA, ValueWriter.value(printing, login.scope(), at,
                    "scope", "the scope of " + block)));
        }
        if (login.level() != null) {
            lines.add(new Level(Printing.NO_SPAN, Printing.NO_TRIVIA, ValueWriter.value(printing, login.level(), at,
                    "level", "the level of " + block)));
        }
        for (int i = 0; i < login.resources().size(); i++) {
            lines.add(new Resource(Printing.NO_SPAN, Printing.NO_TRIVIA, ValueWriter.value(printing,
                    login.resources().get(i), at.part("resources").index(i), null, "a resource of " + block)));
        }
        for (Map.Entry<String, Value> claim : login.claims().entrySet()) {
            StepAddress field = at.part("claims").key(claim.getKey());
            String what = Printing.named("claim", claim.getKey()) + " of " + block;
            lines.add(new Claim(Printing.NO_SPAN, Printing.NO_TRIVIA, printing.stringOrName(claim.getKey(), field,
                    null, what), ValueWriter.value(printing, claim.getValue(), field, null, what)));
        }
        if (login.binding() != null) {
            lines.add(new Bind(Printing.NO_SPAN, Printing.NO_TRIVIA, switch (login.binding()) {
                case DPOP -> AuthFeature.DPOP;
                case TLS -> AuthFeature.TLS;
            }));
        }
        if (login.profile() != null) {
            lines.add(new Profile(Printing.NO_SPAN, Printing.NO_TRIVIA, AuthFeature.FAPI, AuthFeature.FAPI_VERSION));
        }
        origins(login.origins(), at, block).forEach(lines::add);
        return new OAuth(Printing.NO_SPAN, Printing.NO_TRIVIA, printing.name(login.id(), at, "id", "the login"), lines,
                Leading.NONE);
    }

    private List<LoginOrigin> origins(List<Value> origins, StepAddress at, String block) {
        List<LoginOrigin> lines = new ArrayList<>(origins.size());
        for (int i = 0; i < origins.size(); i++) {
            lines.add(new LoginOrigin(Printing.NO_SPAN, Printing.NO_TRIVIA, ValueWriter.value(printing,
                    origins.get(i), at.part("origins").index(i), null, "an origin of " + block)));
        }
        return lines;
    }

    private Auth requests(RequestLogin login) {
        StepAddress at = StepAddress.login(login.id());
        String block = Printing.named("login", login.id());
        Set<String> nextNames = new HashSet<>();
        List<AuthRequest> requests = new ArrayList<>(login.requests().size());
        for (int i = 0; i < login.requests().size(); i++) {
            requests.add(request(login.requests().get(i), at.part("requests").index(i), i, block, nextNames));
        }
        List<HeaderLine> headers = new ArrayList<>();
        RequestLineWriter.headers(printing, login.headers(), at, "headers", headers);
        return new Auth(Printing.NO_SPAN, Printing.NO_TRIVIA, printing.name(login.id(), at, "id", "the login"),
                requests, headers, origins(login.origins(), at, block), Leading.NONE);
    }

    // block: the login, for a message
    private AuthRequest request(LoginRequest request, StepAddress at, int index, String block,
                                Set<String> nextNames) {
        String what = "the request " + (index + 1) + " of " + block;
        io.descoped.dc.dsl.syntax.Value url = ValueWriter.value(printing, request.url(), at, "url", "the URL of "
                + what);
        if (request.url() instanceof FunctionCall) {
            // in a login, a method word that a name follows starts a function, not a request
            printing.report(PrintCodes.NOT_WRITABLE, at, "url", "the URL of " + what + " is a call, which the text"
                    + " writes as a string there: \"${...}\"");
        }
        RequestLineWriter lines = new RequestLineWriter(printing, at, what);
        List<AuthStep> steps = new ArrayList<>(request.next().size() + 1);
        for (int i = 0; i < request.next().size(); i++) {
            Next next = request.next().get(i);
            StepAddress field = at.part("next").index(i);
            Name name = printing.name(next.name(), field, NAME, "the next value");
            if (!nextNames.add(next.name())) {
                printing.report(PrintCodes.DUPLICATE_NEXT, field, NAME, Printing.named("next value", next.name())
                        + " is given twice in " + block + "; the text reads the next values of a login by name");
            }
            steps.add(new io.descoped.dc.dsl.syntax.Next(Printing.NO_SPAN, Printing.NO_TRIVIA, name,
                    QueryWriter.query(printing, next.query(), field.part("query")),
                    ValueWriter.offset(printing, next.add(), field)));
        }
        if (request.expires() != null) {
            steps.add(new Expires(Printing.NO_SPAN, Printing.NO_TRIVIA,
                    QueryWriter.query(printing, request.expires(), at.part("expires"))));
        }
        return new AuthRequest(Printing.NO_SPAN, Printing.NO_TRIVIA, FunctionWriter.method(request.method()), url,
                lines.lines(request.login(), request.signer(), null, request.headers(), request.body(), request.retry(),
                        request.accept()), steps,
                Leading.NONE);
    }
}
