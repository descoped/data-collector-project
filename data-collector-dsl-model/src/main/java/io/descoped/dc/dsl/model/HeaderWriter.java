package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Limits;
import io.descoped.dc.api.model.api.LimitsFor;
import io.descoped.dc.api.model.api.Source;
import io.descoped.dc.dsl.api.AtMost;
import io.descoped.dc.dsl.api.BlockedBody;
import io.descoped.dc.dsl.api.BlockedStatus;
import io.descoped.dc.dsl.api.BusyStatus;
import io.descoped.dc.dsl.api.Certificate;
import io.descoped.dc.dsl.api.LimitKind;
import io.descoped.dc.dsl.api.LimitLine;
import io.descoped.dc.dsl.api.SourceLine;
import io.descoped.dc.dsl.api.StartWith;
import io.descoped.dc.dsl.model.api.RequestLineWriter;
import io.descoped.dc.dsl.model.auth.LoginWriter;
import io.descoped.dc.dsl.model.core.Printing;
import io.descoped.dc.dsl.model.core.ValueWriter;
import io.descoped.dc.dsl.syntax.Header;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Parameter;
import io.descoped.dc.dsl.syntax.Topic;

import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The lines of the specification before its functions, the mirror of {@link HeaderReader}, in the order
 * <code>topic</code>, <code>parameter</code>, <code>source</code>, <code>auth</code> ({@link LoginWriter}): the source
 * with a block of its <code>header</code> lines, its <code>certificate</code>, its <code>limits</code> block and its
 * <code>limits for</code> blocks when it has any. A field of the specification has no address in a diagnostic, only
 * its field.
 */
final class HeaderWriter {

    private static final String PARAMETERS = "parameters";
    private static final String SOURCE = "source";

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
    private io.descoped.dc.dsl.api.Source source(Source source) {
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
            lines.add(new io.descoped.dc.dsl.api.Limits(Printing.NO_SPAN, Printing.NO_TRIVIA, false, null,
                    limitLines(source.limits(), "source.limits", "the limits of the source"), Leading.NONE));
        }
        for (int i = 0; i < source.limitsFor().size(); i++) {
            LimitsFor limits = source.limitsFor().get(i);
            String field = "source.limitsFor[" + i + "]";
            String what = "the limits for block " + (i + 1) + " of the source";
            lines.add(new io.descoped.dc.dsl.api.Limits(Printing.NO_SPAN, Printing.NO_TRIVIA, true,
                    ValueWriter.value(printing, limits.origin(), null, field + ".origin", "the origin of " + what),
                    limitLines(limits.limits(), field, what), Leading.NONE));
        }
        return new io.descoped.dc.dsl.api.Source(Printing.NO_SPAN, Printing.NO_TRIVIA, url, lines,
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
}
