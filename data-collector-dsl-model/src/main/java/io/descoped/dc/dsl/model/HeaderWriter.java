package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.JwtIdentity;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.dsl.syntax.Audience;
import io.descoped.dc.dsl.syntax.Bundle;
import io.descoped.dc.dsl.syntax.Certificate;
import io.descoped.dc.dsl.syntax.Claim;
import io.descoped.dc.dsl.syntax.Header;
import io.descoped.dc.dsl.syntax.Identity;
import io.descoped.dc.dsl.syntax.Issuer;
import io.descoped.dc.dsl.syntax.JwtLine;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Limit;
import io.descoped.dc.dsl.syntax.Scope;
import io.descoped.dc.dsl.syntax.TimeToLive;
import io.descoped.dc.dsl.syntax.Topic;
import io.descoped.dc.dsl.syntax.Var;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The lines of the specification before its functions, the mirror of {@link HeaderReader} and
 * {@link IdentityReader}, in the order <code>topic</code>, <code>limit</code>, <code>header</code>,
 * <code>certificate</code>, <code>var</code>, <code>identity</code>, <code>auth</code> ({@link LoginWriter}): a
 * specification without an entry limit has no
 * <code>limit</code> line, a variable without a value is <code>var name</code>, and an identity has its lines in the
 * order of the model's fields, its claims last. A field of the specification or of an identity has no address in a
 * diagnostic, only its field.
 */
final class HeaderWriter {

    private static final String IDENTITIES = "identities";
    private static final String VARIABLES = "variables";
    private static final String IDENTITY = "identity";

    private final Printing printing;

    HeaderWriter(Printing printing) {
        this.printing = printing;
    }

    List<Header> headers(Specification specification) {
        List<Header> lines = new ArrayList<>();
        lines.add(new Topic(Printing.NO_SPAN, Printing.NO_TRIVIA,
                ValueWriter.plain(printing, specification.topic(), null, "topic", "the topic")));
        if (specification.entryLimit() != null) {
            lines.add(new Limit(Printing.NO_SPAN, Printing.NO_TRIVIA, Printing.integer(specification.entryLimit())));
        }
        RequestLineWriter.headers(printing, specification.headers(), null, "headers", lines);
        if (specification.certificate() != null) {
            lines.add(new Certificate(Printing.NO_SPAN, Printing.NO_TRIVIA, ValueWriter.plain(printing,
                    specification.certificate(), null, "certificate", "the certificate")));
        }
        for (Map.Entry<String, Value> variable : specification.variables().entrySet()) {
            String name = variable.getKey();
            lines.add(new Var(Printing.NO_SPAN, Printing.NO_TRIVIA,
                    printing.name(name, null, VARIABLES, "the variable"), variable.getValue() == null ? null
                    : ValueWriter.value(printing, variable.getValue(), null, VARIABLES, "the value of "
                    + Printing.named("variable", name))));
        }
        Set<String> ids = new HashSet<>();
        for (JwtIdentity identity : specification.identities()) {
            if (!ids.add(identity.id())) {
                printing.report(PrintCodes.DUPLICATE_IDENTITY, null, IDENTITIES, Printing.named(IDENTITY,
                        identity.id()) + " is there twice; the text names each identity once, by its id");
            }
            lines.add(identity(identity));
        }
        Set<String> loginIds = new HashSet<>();
        LoginWriter logins = new LoginWriter(printing);
        for (Login login : specification.logins()) {
            if (!loginIds.add(login.id())) {
                printing.report(PrintCodes.DUPLICATE_AUTH, null, "logins", Printing.named("login", login.id())
                        + " is there twice; the text names each login once, by its id");
            }
            lines.add(logins.login(login));
        }
        return lines;
    }

    private Identity identity(JwtIdentity identity) {
        String block = Printing.named(IDENTITY, identity.id());
        List<JwtLine> lines = new ArrayList<>();
        lines.add(new Bundle(Printing.NO_SPAN, Printing.NO_TRIVIA, ValueWriter.plain(printing, identity.bundle(),
                null, IDENTITIES, "the bundle of " + block)));
        lines.add(new Issuer(Printing.NO_SPAN, Printing.NO_TRIVIA, value(identity.issuer(), "the issuer of " + block)));
        lines.add(new Audience(Printing.NO_SPAN, Printing.NO_TRIVIA, value(identity.audience(),
                "the audience of " + block)));
        lines.add(new Scope(Printing.NO_SPAN, Printing.NO_TRIVIA, value(identity.scope(), "the scope of " + block)));
        lines.add(new TimeToLive(Printing.NO_SPAN, Printing.NO_TRIVIA, value(identity.timeToLive(),
                "the time to live of " + block)));
        identity.claims().forEach((name, value) -> lines.add(new Claim(Printing.NO_SPAN, Printing.NO_TRIVIA,
                printing.stringOrName(name, null, IDENTITIES, "the claim of " + block), value(value, "the claim '"
                + Printing.shown(name) + "' of " + block))));
        return new Identity(Printing.NO_SPAN, Printing.NO_TRIVIA,
                printing.name(identity.id(), null, IDENTITIES, "the identity"), lines, Leading.NONE);
    }

    private io.descoped.dc.dsl.syntax.Value value(Value value, String what) {
        return ValueWriter.value(printing, value, null, IDENTITIES, what);
    }
}
