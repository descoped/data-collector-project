package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.JwtIdentity;
import io.descoped.dc.api.model.Limits;
import io.descoped.dc.api.model.LimitsFor;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Source;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.dsl.syntax.AtMost;
import io.descoped.dc.dsl.syntax.Audience;
import io.descoped.dc.dsl.syntax.BlockedBody;
import io.descoped.dc.dsl.syntax.BlockedStatus;
import io.descoped.dc.dsl.syntax.BusyStatus;
import io.descoped.dc.dsl.syntax.Bundle;
import io.descoped.dc.dsl.syntax.Certificate;
import io.descoped.dc.dsl.syntax.Claim;
import io.descoped.dc.dsl.syntax.Header;
import io.descoped.dc.dsl.syntax.Identity;
import io.descoped.dc.dsl.syntax.Issuer;
import io.descoped.dc.dsl.syntax.JwtLine;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.LimitKind;
import io.descoped.dc.dsl.syntax.LimitLine;
import io.descoped.dc.dsl.syntax.Scope;
import io.descoped.dc.dsl.syntax.TimeToLive;
import io.descoped.dc.dsl.syntax.Topic;
import io.descoped.dc.dsl.syntax.Parameter;
import io.descoped.dc.dsl.syntax.StartWith;
import io.descoped.dc.dsl.syntax.SourceLine;

import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The lines of the specification before its functions, the mirror of {@link HeaderReader} and
 * {@link IdentityReader}, in the order <code>topic</code>, <code>parameter</code>, <code>source</code>,
 * <code>identity</code>, <code>auth</code> ({@link LoginWriter}): the source with a block of its <code>header</code>
 * lines, its <code>certificate</code>, its <code>limits</code> block and its <code>limits for</code> blocks when it has
 * any, and an identity with its lines in the order of the
 * model's fields, its claims last. A field of the specification or of an identity has no address in a
 * diagnostic, only its field.
 */
final class HeaderWriter {

    private static final String IDENTITIES = "identities";
    private static final String PARAMETERS = "parameters";
    private static final String SOURCE = "source";
    private static final String IDENTITY = "identity";

    private final Printing printing;

    HeaderWriter(Printing printing) {
        this.printing = printing;
    }

    List<Header> headers(Specification specification) {
        List<Header> lines = new ArrayList<>();
        lines.add(new Topic(Printing.NO_SPAN, Printing.NO_TRIVIA,
                ValueWriter.template(printing, specification.topic(), null, "topic", "the topic")));
        for (Map.Entry<String, Value> parameter : specification.parameters().entrySet()) {
            String name = parameter.getKey();
            lines.add(new Parameter(Printing.NO_SPAN, Printing.NO_TRIVIA,
                    printing.name(name, null, PARAMETERS, "the parameter"), ValueWriter.value(printing,
                    parameter.getValue(), null, PARAMETERS, "the default of " + Printing.named("parameter", name))));
        }
        if (specification.source() != null) {
            lines.add(source(specification.source()));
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

    // the source, with a block when it has a header, a signer, a certificate or a limit
    private io.descoped.dc.dsl.syntax.Source source(Source source) {
        io.descoped.dc.dsl.syntax.Value url = ValueWriter.value(printing, source.url(), null, SOURCE,
                "the URL of the source");
        List<SourceLine> lines = new ArrayList<>();
        RequestLineWriter.headers(printing, source.headers(), null, SOURCE, lines);
        if (source.signer() != null) {
            lines.add(ValueWriter.signer(printing, source.signer(), null, SOURCE, "the source"));
        }
        if (source.certificate() != null) {
            lines.add(new Certificate(Printing.NO_SPAN, Printing.NO_TRIVIA, ValueWriter.plain(printing,
                    source.certificate(), null, SOURCE, "the certificate")));
        }
        if (source.limits() != null) {
            lines.add(new io.descoped.dc.dsl.syntax.Limits(Printing.NO_SPAN, Printing.NO_TRIVIA, false, null,
                    limitLines(source.limits(), "source.limits", "the limits of the source"), Leading.NONE));
        }
        for (int i = 0; i < source.limitsFor().size(); i++) {
            LimitsFor limits = source.limitsFor().get(i);
            String field = "source.limitsFor[" + i + "]";
            String what = "the limits for block " + (i + 1) + " of the source";
            lines.add(new io.descoped.dc.dsl.syntax.Limits(Printing.NO_SPAN, Printing.NO_TRIVIA, true,
                    ValueWriter.value(printing, limits.origin(), null, field + ".origin", "the origin of " + what),
                    limitLines(limits.limits(), field, what), Leading.NONE));
        }
        return new io.descoped.dc.dsl.syntax.Source(Printing.NO_SPAN, Printing.NO_TRIVIA, url, lines,
                lines.isEmpty() ? null : Leading.NONE);
    }

    // the lines of a block of limits, in one order: the caps, the start, the statuses busy and blocked, the size
    private List<LimitLine> limitLines(Limits limits, String field, String what) {
        List<LimitLine> lines = new ArrayList<>();
        if (limits.atOnce() != null) {
            lines.add(new AtMost(Printing.NO_SPAN, Printing.NO_TRIVIA, Printing.integer(limits.atOnce()),
                    LimitKind.AT_ONCE));
        }
        if (limits.rate() != null) {
            lines.add(new AtMost(Printing.NO_SPAN, Printing.NO_TRIVIA, Printing.integer(limits.rate().requests()),
                    limits.rate().per() == ChronoUnit.SECONDS ? LimitKind.PER_SECOND : LimitKind.PER_MINUTE));
        }
        if (limits.startWith() != null) {
            lines.add(new StartWith(Printing.NO_SPAN, Printing.NO_TRIVIA, Printing.integer(limits.startWith())));
        }
        Set<Integer> busy = new HashSet<>();
        for (Integer status : limits.busyWhen()) {
            if (busy.add(status)) {
                lines.add(new BusyStatus(Printing.NO_SPAN, Printing.NO_TRIVIA, Printing.integer(status)));
            } else {
                duplicate(field, what, status, "busy when");
            }
        }
        Set<Integer> blocked = new HashSet<>();
        for (Integer status : limits.blockedWhen()) {
            if (blocked.add(status)) {
                lines.add(new BlockedStatus(Printing.NO_SPAN, Printing.NO_TRIVIA, Printing.integer(status)));
            } else {
                duplicate(field, what, status, "blocked when");
            }
        }
        if (limits.blockedUnder() != null) {
            lines.add(new BlockedBody(Printing.NO_SPAN, Printing.NO_TRIVIA, Printing.integer(limits.blockedUnder())));
        }
        return lines;
    }

    private void duplicate(String field, String what, int status, String line) {
        printing.report(PrintCodes.DUPLICATE_LIMIT, null, field, "the status " + status + " is twice in " + line
                + " of " + what + "; the text names it once");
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
