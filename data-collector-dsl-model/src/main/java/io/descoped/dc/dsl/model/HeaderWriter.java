package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Cost;
import io.descoped.dc.api.model.api.HeaderRead;
import io.descoped.dc.api.model.api.Limits;
import io.descoped.dc.api.model.api.UnitBudget;
import io.descoped.dc.api.model.api.LimitsFor;
import io.descoped.dc.api.model.api.Source;
import io.descoped.dc.dsl.api.AtMost;
import io.descoped.dc.dsl.api.BlockedBody;
import io.descoped.dc.dsl.api.BlockedStatus;
import io.descoped.dc.dsl.api.Budget;
import io.descoped.dc.dsl.api.BudgetLine;
import io.descoped.dc.dsl.api.BusyStatus;
import io.descoped.dc.dsl.api.CostAnswer;
import io.descoped.dc.dsl.api.LeftFrom;
import io.descoped.dc.dsl.api.RenewsForm;
import io.descoped.dc.dsl.api.RenewsFrom;
import io.descoped.dc.dsl.api.Certificate;
import io.descoped.dc.dsl.api.LimitKind;
import io.descoped.dc.dsl.api.LimitLine;
import io.descoped.dc.dsl.api.SourceLine;
import io.descoped.dc.dsl.api.StartWith;
import io.descoped.dc.dsl.model.api.QueryWriter;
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
import java.util.function.IntFunction;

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
        lines.add(new Topic(Printing.NO_SPAN, printing.trivia(PrintNotes.Place.topic(), false),
                ValueWriter.template(printing, specification.topic(), null, "topic", "the topic")));
        for (Map.Entry<String, Value> parameter : specification.parameters().entrySet()) {
            String name = parameter.getKey();
            lines.add(new Parameter(Printing.NO_SPAN, printing.trivia(PrintNotes.Place.parameter(name), false),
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
                        + " appears twice; a specification names each login once, by its id");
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
        return new io.descoped.dc.dsl.api.Source(Printing.NO_SPAN, printing.trivia(PrintNotes.Place.source(), true),
                url, lines,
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
        statuses(lines, limits.busyWhen(), field, what, "busy when",
                status -> new BusyStatus(Printing.NO_SPAN, Printing.NO_TRIVIA, Printing.integer(status)));
        statuses(lines, limits.blockedWhen(), field, what, "blocked when",
                status -> new BlockedStatus(Printing.NO_SPAN, Printing.NO_TRIVIA, Printing.integer(status)));
        if (limits.blockedUnder() != null) {
            lines.add(new BlockedBody(Printing.NO_SPAN, Printing.NO_TRIVIA, Printing.integer(limits.blockedUnder())));
        }
        for (int i = 0; i < limits.budgets().size(); i++) {
            lines.add(budget(limits.budgets().get(i), field + ".budgets[" + i + "]", "budget " + (i + 1) + " of "
                    + what));
        }
        for (int i = 0; i < limits.costs().size(); i++) {
            lines.add(cost(limits.costs().get(i), field + ".costs[" + i + "]", "cost " + (i + 1) + " of " + what));
        }
        return lines;
    }

    // the lines of the statuses of one kind, each once: a status listed twice is reported, not written twice
    private void statuses(List<LimitLine> lines, List<Integer> statuses, String field, String what, String words,
                          IntFunction<LimitLine> line) {
        Set<Integer> seen = new HashSet<>();
        for (Integer status : statuses) {
            if (seen.add(status)) {
                lines.add(line.apply(status));
            } else {
                duplicate(field, what, status, words);
            }
        }
    }

    // a budget: its units, its window, fixed, and its block when the source says something of it
    private LimitLine budget(UnitBudget budget, String field, String what) {
        List<BudgetLine> lines = new ArrayList<>();
        if (budget.left() != null) {
            lines.add(new LeftFrom(Printing.NO_SPAN, Printing.NO_TRIVIA, header(budget.left(), field + ".left",
                    what)));
        }
        if (budget.renews() != null) {
            lines.add(new RenewsFrom(Printing.NO_SPAN, Printing.NO_TRIVIA, header(budget.renews().from(),
                    field + ".renews", what), switch (budget.renews().form()) {
                        case SECONDS -> RenewsForm.SECONDS;
                        case EPOCH_SECONDS -> RenewsForm.EPOCH_SECONDS;
                        case DATE -> RenewsForm.DATE;
                    }));
        }
        return new Budget(Printing.NO_SPAN, Printing.NO_TRIVIA, Printing.integer(budget.units()),
                RequestLineWriter.duration(printing, budget.window(), null, field + ".window", "the window of "
                        + what), budget.fixed(), lines, lines.isEmpty() ? null : Leading.NONE);
    }

    // a cost line: its units, what its answer does, and the requests it holds for
    private LimitLine cost(Cost cost, String field, String what) {
        CostAnswer answer = switch (cost.reading()) {
            case null -> null;
            case Cost.PerItem(var units, var query) -> new CostAnswer.PerItem(Printing.integer(units),
                    QueryWriter.query(printing, query, null));
            case Cost.Told(Cost.HeaderNumber number) -> new CostAnswer.ToldByHeader(ValueWriter.plain(printing,
                    number.header(), null, field + ".reading", "the header of " + what));
            case Cost.Told(Cost.BodyNumber number) -> new CostAnswer.ToldByQuery(QueryWriter.query(printing,
                    number.query(), null));
        };
        return new io.descoped.dc.dsl.api.Cost(Printing.NO_SPAN, Printing.NO_TRIVIA, Printing.integer(cost.units()),
                answer, cost.method(), cost.path() == null ? null : ValueWriter.plain(printing, cost.path(), null,
                field + ".path", "the path of " + what));
    }

    // the header a number is read from
    private io.descoped.dc.dsl.api.HeaderRead header(HeaderRead read, String field, String what) {
        return new io.descoped.dc.dsl.api.HeaderRead(Printing.NO_SPAN, ValueWriter.plain(printing, read.header(),
                null, field, "the header of " + what), read.item() == null ? null : ValueWriter.plain(printing,
                read.item(), null, field, "the item of " + what), read.key() == null ? null
                : ValueWriter.plain(printing, read.key(), null, field, "the key of " + what));
    }

    private void duplicate(String field, String what, int status, String line) {
        printing.report(PrintCodes.DUPLICATE_LIMIT, null, field, "the status " + status + " appears twice in " + line
                + " of " + what + "; a specification names it once");
    }
}
