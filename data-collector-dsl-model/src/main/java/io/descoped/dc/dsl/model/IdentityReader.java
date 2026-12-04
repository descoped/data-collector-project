package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.JwtIdentity;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.dsl.syntax.Audience;
import io.descoped.dc.dsl.syntax.Bundle;
import io.descoped.dc.dsl.syntax.Claim;
import io.descoped.dc.dsl.syntax.Identity;
import io.descoped.dc.dsl.syntax.Issuer;
import io.descoped.dc.dsl.syntax.JwtLine;
import io.descoped.dc.dsl.syntax.Scope;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.TimeToLive;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One identity: each of its lines but <code>claim</code> once, and all of <code>bundle</code>, <code>issuer</code>,
 * <code>audience</code>, <code>scope</code> and <code>ttl</code>.
 */
final class IdentityReader {

    // the words of the lines an identity must have, in the order of the model's fields
    private static final String BUNDLE = "bundle";
    private static final String ISSUER = "issuer";
    private static final String AUDIENCE = "audience";
    private static final String SCOPE = "scope";
    private static final String TTL = "ttl";
    private static final List<String> REQUIRED = List.of(BUNDLE, ISSUER, AUDIENCE, SCOPE, TTL);
    // what a missing line takes, so that the reading goes on
    private static final String STAND_IN = "-";

    private final Reading reading;
    private final Identity identity;
    private final String id;
    private final String block;
    private final Map<String, Span> seen = new HashMap<>();
    private final Map<String, Span> claimNames = new HashMap<>();
    private final Map<String, Value> claims = new LinkedHashMap<>();
    private final Map<String, Value> values = new HashMap<>();
    private String bundle;

    IdentityReader(Reading reading, Identity identity) {
        this.reading = reading;
        this.identity = identity;
        this.id = identity.name().text();
        this.block = Reading.block("identity", identity.name());
    }

    JwtIdentity read() {
        reading.put(new SourceMap.Key(SourceMap.Key.IDENTITY, id, null, 0), identity.span());
        for (JwtLine line : identity.lines()) {
            switch (line) {
                case Bundle bundleLine -> bundle(bundleLine);
                case Issuer issuer -> value(ISSUER, ISSUER, issuer.span(), issuer.value());
                case Audience audience -> value(AUDIENCE, AUDIENCE, audience.span(), audience.value());
                case Scope scope -> value(SCOPE, SCOPE, scope.span(), scope.value());
                case TimeToLive ttl -> value(TTL, "timeToLive", ttl.span(), ttl.value());
                case Claim claim -> claim(claim);
            }
        }
        for (String word : REQUIRED) {
            if (!seen.containsKey(word)) {
                reading.report(ModelCodes.MISSING_LINE, identity.name().span(), block + " has no '" + word
                        + "' line");
            }
        }
        return new JwtIdentity(id, bundle == null ? STAND_IN : bundle, valueOf(ISSUER), valueOf(AUDIENCE),
                valueOf(SCOPE), valueOf(TTL), claims);
    }

    private void bundle(Bundle line) {
        if (first(BUNDLE, BUNDLE, line.span())) {
            bundle = ValueReader.name(reading, line.bundle(), "the bundle of " + block);
        }
    }

    private void value(String word, String field, Span span, io.descoped.dc.dsl.syntax.Value value) {
        if (first(word, field, span)) {
            values.put(word, ValueReader.value(reading, value));
        }
    }

    private void claim(Claim claim) {
        String name = reading.stringOrName(claim.name(), "the name of the claim");
        reading.put(new SourceMap.Key(SourceMap.Key.CLAIM, id, name, 0), claim.span());
        Value value = ValueReader.value(reading, claim.value());
        if (reading.unique(claimNames, claim.name(), ModelCodes.DUPLICATE_CLAIM, "the claim")) {
            claims.put(name, value);
        }
    }

    // whether the line is the first of its kind; its place is under the model's field
    private boolean first(String word, String field, Span span) {
        if (!reading.once(seen, word, span, block)) {
            return false;
        }
        reading.put(new SourceMap.Key(SourceMap.Key.IDENTITY, id, field, 0), span);
        return true;
    }

    private Value valueOf(String word) {
        Value value = values.get(word);
        return value == null ? new Template(STAND_IN) : value;
    }
}
