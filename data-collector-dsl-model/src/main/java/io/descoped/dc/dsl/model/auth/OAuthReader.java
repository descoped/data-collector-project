package io.descoped.dc.dsl.model.auth;

import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.auth.Audience;
import io.descoped.dc.api.model.auth.ClientProof.Kind;
import io.descoped.dc.api.model.auth.OAuthGrant;
import io.descoped.dc.api.model.auth.OAuthLogin;
import io.descoped.dc.api.model.auth.OAuthProfile;
import io.descoped.dc.api.model.auth.TokenBinding;
import io.descoped.dc.api.plan.AuthCodes;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.auth.AuthFeature;
import io.descoped.dc.dsl.auth.Bind;
import io.descoped.dc.dsl.auth.Claim;
import io.descoped.dc.dsl.auth.ClientId;
import io.descoped.dc.dsl.auth.ClientProof;
import io.descoped.dc.dsl.auth.Grant;
import io.descoped.dc.dsl.auth.Issuer;
import io.descoped.dc.dsl.auth.Level;
import io.descoped.dc.dsl.auth.LoginOrigin;
import io.descoped.dc.dsl.auth.OAuth;
import io.descoped.dc.dsl.auth.OAuthLine;
import io.descoped.dc.dsl.auth.Profile;
import io.descoped.dc.dsl.auth.Redirect;
import io.descoped.dc.dsl.auth.Resource;
import io.descoped.dc.dsl.auth.Scope;
import io.descoped.dc.dsl.model.core.Reading;
import io.descoped.dc.dsl.model.core.ValueReader;
import io.descoped.dc.dsl.syntax.Span;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One <code>oauth</code> login: its <code>issuer</code>, its <code>client id</code> once and its proof of the client
 * once, <code>client certificate</code>, <code>key</code>, <code>secret</code> or <code>tls</code> (both required,
 * which the parser cannot hold, since the lines start with <code>client</code>), its <code>grant</code> (with the name
 * of its refresh token, or of the journey it goes through), its <code>redirect</code> and its <code>level</code>, of
 * the authorization code grant alone, which requires its redirect ({@code auth.not-for-grant}), its
 * <code>scope</code>, its <code>resource</code> lines in order, its <code>claim</code> lines
 * by a name of their own, its <code>audience</code>, its <code>bind</code> and its <code>profile</code>, and its
 * <code>for</code> lines. A login is at {@code StepAddress.login(id)} in the source map, from its first word; its lines
 * at {@code .part(field)}, with the name of the field of {@code OAuthLogin}: {@code issuer}, {@code clientId},
 * {@code client}, {@code grant}, {@code redirect}, {@code scope}, {@code level}, {@code audience}, {@code binding} and
 * {@code profile}, the name of a refresh token at {@code .part("refreshToken")}, the name of the journey at
 * {@code .part("journey")}, a resource at {@code .part("resources").index(i)}, a claim at
 * {@code .part("claims").key(name)} and an origin at {@code .part("origins").index(i)}.
 */
public final class OAuthReader {

    // what a line the text left out takes, so that the reading goes on
    private static final String STAND_IN = "-";

    private final Reading reading;
    private final OAuth oauth;
    private final String id;
    private final StepAddress at;
    private final Map<String, Span> seen = new HashMap<>();
    private final Map<String, Span> claimNames = new HashMap<>();
    private final Map<String, Value> claims = new LinkedHashMap<>();
    private final List<Value> resources = new ArrayList<>();
    private final List<Value> origins = new ArrayList<>();
    private Value issuer;
    private Value clientId;
    private io.descoped.dc.api.model.auth.ClientProof proof;
    private OAuthGrant grant = OAuthGrant.JWT_BEARER;
    private Value scope;
    private String refreshToken;
    private String journey;
    private Value redirect;
    private Span redirectSpan;
    private Value level;
    private Span levelSpan;
    private Audience audience = Audience.ISSUER;
    private TokenBinding binding;
    private OAuthProfile profile;

    public OAuthReader(Reading reading, OAuth oauth) {
        this.reading = reading;
        this.oauth = oauth;
        this.id = oauth.name().text();
        this.at = StepAddress.login(id);
    }

    public OAuthLogin read() {
        reading.put(at, oauth.span());
        for (OAuthLine line : oauth.lines()) {
            switch (line) {
                case Issuer written -> {
                    if (first("issuer", written.span())) {
                        issuer = ValueReader.value(reading, written.value());
                    }
                }
                case ClientId written -> clientId(written);
                case ClientProof written -> proof(written);
                case Grant written -> {
                    if (first("grant", written.span())) {
                        grant = switch (written.kind()) {
                            case JWT_BEARER -> OAuthGrant.JWT_BEARER;
                            case CLIENT_CREDENTIALS -> OAuthGrant.CLIENT_CREDENTIALS;
                            case REFRESH_TOKEN -> OAuthGrant.REFRESH_TOKEN;
                            case AUTHORIZATION_CODE -> OAuthGrant.AUTHORIZATION_CODE;
                        };
                        if (written.refreshToken() != null) {
                            reading.put(at.part("refreshToken"), written.refreshToken().span());
                            refreshToken = ValueReader.name(reading, written.refreshToken(), "the refresh token of "
                                    + Reading.block("oauth login", oauth.name()));
                        }
                        if (written.journey() != null) {
                            reading.put(at.part("journey"), written.journey().span());
                            journey = written.journey().text();
                        }
                    }
                }
                case Redirect written -> {
                    if (first("redirect", written.span())) {
                        redirect = ValueReader.value(reading, written.value());
                        redirectSpan = written.span();
                    }
                }
                case Level written -> {
                    if (first("level", written.span())) {
                        level = ValueReader.value(reading, written.value());
                        levelSpan = written.span();
                    }
                }
                case io.descoped.dc.dsl.auth.Audience written -> {
                    if (first("audience", written.span())) {
                        audience = Audience.TOKEN_ENDPOINT;
                    }
                }
                case Bind written -> {
                    if (first("binding", written.span())) {
                        binding = AuthFeature.DPOP.equals(written.kind()) ? TokenBinding.DPOP : TokenBinding.TLS;
                    }
                }
                case Profile written -> {
                    if (first("profile", written.span())) {
                        profile = OAuthProfile.FAPI_2;
                    }
                }
                case Scope written -> {
                    if (first("scope", written.span())) {
                        scope = ValueReader.value(reading, written.value());
                    }
                }
                case Resource written -> {
                    reading.put(at.part("resources").index(resources.size()), written.span());
                    resources.add(ValueReader.value(reading, written.value()));
                }
                case Claim claim -> claim(claim);
                case LoginOrigin origin -> {
                    reading.put(at.part("origins").index(origins.size()), origin.span());
                    origins.add(ValueReader.value(reading, origin.origin()));
                }
            }
        }
        String block = Reading.block("oauth login", oauth.name());
        if (clientId == null) {
            reading.report(AuthCodes.MISSING_LINE, oauth.name().span(), block + " has no client id line: the"
                    + " grant names the client by its id");
        }
        if (proof == null) {
            reading.report(AuthCodes.CLIENT_PROOF, oauth.name().span(), block + " has no line of how its client"
                    + " proves itself: client certificate, client key, client secret or client tls");
        }
        // redirect and level are the authorization code grant's, and it requires its redirect
        boolean code = grant == OAuthGrant.AUTHORIZATION_CODE;
        if (code && redirect == null) {
            reading.report(AuthCodes.NOT_FOR_GRANT, oauth.name().span(), block + " has the authorization code"
                    + " grant and no redirect line: the issuer sends the person's browser to the client's redirect"
                    + " URI, which dc catches");
        }
        if (!code && redirect != null) {
            reading.report(AuthCodes.NOT_FOR_GRANT, redirectSpan, "a redirect line in " + block + ", whose grant is "
                    + grant.written() + ": only the authorization code grant has a redirect URI");
        }
        if (!code && level != null) {
            reading.report(AuthCodes.NOT_FOR_GRANT, levelSpan, "a level line in " + block + ", whose grant is "
                    + grant.written() + ": only the authorization code grant asks for a level of the person's"
                    + " login");
        }
        // the parser refuses a login without its issuer or its grant
        return new OAuthLogin(id, orStandIn(issuer), orStandIn(clientId), proof == null
                ? new io.descoped.dc.api.model.auth.ClientProof(Kind.CERTIFICATE, STAND_IN) : proof, grant,
                grant == OAuthGrant.REFRESH_TOKEN ? orStandIn(refreshToken) : null,
                code ? orStandIn(journey) : null, code ? orStandIn(redirect) : null, scope, code ? level : null,
                resources, claims, audience, binding, profile, origins);
    }

    private void clientId(ClientId line) {
        Span first = seen.putIfAbsent("client id", line.span());
        if (first != null) {
            reading.report(AuthCodes.MISSING_LINE, line.span(), "a second client id line; the first is at "
                    + first.line() + ":" + first.column());
            return;
        }
        reading.put(at.part("clientId"), line.span());
        clientId = ValueReader.value(reading, line.value());
    }

    private void proof(ClientProof line) {
        Span first = seen.putIfAbsent("client proof", line.span());
        if (first != null) {
            reading.report(AuthCodes.CLIENT_PROOF, line.span(), "a second line of how the client proves itself: it"
                    + " proves itself one way; the first is at " + first.line() + ":" + first.column());
            return;
        }
        reading.put(at.part("client"), line.span());
        Kind kind = switch (line.kind()) {
            case CERTIFICATE -> Kind.CERTIFICATE;
            case KEY -> Kind.KEY;
            case SECRET -> Kind.SECRET;
            case TLS -> Kind.TLS;
        };
        proof = new io.descoped.dc.api.model.auth.ClientProof(kind, ValueReader.name(reading, line.name(), "the client "
                + kind.written() + " of " + Reading.block("oauth login", oauth.name())));
    }

    private void claim(Claim claim) {
        String name = reading.stringOrName(claim.name(), "the name of the claim");
        Value value = ValueReader.value(reading, claim.value());
        if (reading.unique(claimNames, claim.name(), AuthCodes.DUPLICATE_CLAIM, "the claim")) {
            reading.put(at.part("claims").key(name), claim.span());
            claims.put(name, value);
        }
    }

    // whether the line is the first of its kind; its place is under the model's field
    private boolean first(String field, Span span) {
        if (!reading.once(seen, field, span)) {
            return false;
        }
        reading.put(at.part(field), span);
        return true;
    }

    private static Value orStandIn(Value value) {
        return value == null ? new Template(STAND_IN) : value;
    }

    private static String orStandIn(String name) {
        return name == null ? STAND_IN : name;
    }
}
