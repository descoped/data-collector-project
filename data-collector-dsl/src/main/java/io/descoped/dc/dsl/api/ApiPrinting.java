package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.core.FeaturePrinting;
import io.descoped.dc.dsl.core.Line;
import io.descoped.dc.dsl.core.Printer;
import io.descoped.dc.dsl.syntax.BooleanLiteral;
import io.descoped.dc.dsl.syntax.CallArgument;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.RawLiteral;
import io.descoped.dc.dsl.syntax.RequestLine;
import io.descoped.dc.dsl.syntax.SettingValue;
import io.descoped.dc.dsl.syntax.Statement;
import io.descoped.dc.dsl.syntax.Value;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static io.descoped.dc.dsl.core.Line.COMMA;
import static io.descoped.dc.dsl.core.Line.EQUALS;
import static io.descoped.dc.dsl.core.Line.OPEN;
import static io.descoped.dc.dsl.core.Printer.required;

/**
 * The printing of the statements of {@code api}: the source and its lines and limits, requests and feeds, their lines,
 * their paging values, and the steps on an answer. The other features print the statements they own with the helpers
 * of this class that write what {@code api} owns: a query, a signer, a fetcher.
 */
// Public for BuiltIn, which composes the features, and not part of the API: its signatures take types of
// io.descoped.dc.dsl.core, which the module does not export.
@SuppressWarnings("exports")
public final class ApiPrinting implements FeaturePrinting {

    /** Prints the statements of {@code api}. */
    public ApiPrinting() {
    }

    @Override
    public boolean print(Statement statement, Printer printer) {
        switch (statement) {
            case Source source -> source(source, printer);
            case SourceLine line -> sourceLine(line, printer);
            case LimitLine line -> limitLine(line, printer);
            case Request request -> request(request, printer);
            case Feed feed -> feed(feed, printer);
            case RequestLine line -> {
                if (!requestLine(line, printer)) {
                    return false;
                }
            }
            case FeedLine line -> feedLine(line, printer);
            case Step step -> step(step, printer);
            case ItemVariable variable -> printer.line(variable.trivia(),
                    query(new Line().word("var").name(variable.name()).word(EQUALS), variable.query()));
            case StateEntry entry -> printer.line(entry.trivia(), new Line().name(entry.name()).word(EQUALS)
                    .value(entry.value()));
            default -> {
                return false;
            }
        }
        return true;
    }

    // the source: its URL, and its block when it has one
    private static void source(Source source, Printer printer) {
        Line line = new Line().word("source").value(required(source.url(), "the URL of the source"));
        if (source.close() == null) {
            printer.line(source.trivia(), line);
            return;
        }
        printer.open(source.trivia(), line.word(OPEN));
        printer.block(source.trivia(), source.lines(), source.close());
    }

    private static void sourceLine(SourceLine line, Printer printer) {
        switch (line) {
            case HeaderLine header -> headerLine(header, printer);
            case SignedBy signed -> printer.line(signed.trivia(), signer(new Line(), signed));
            case Certificate certificate -> printer.line(certificate.trivia(), new Line().word("certificate")
                    .word(certificate.bundle().written()));
            case Limits limits -> {
                Line open = new Line().word("limits");
                if (limits.forOrigin()) {
                    open.word("for").value(required(limits.origin(), "the origin of the limits"));
                }
                printer.open(limits.trivia(), open.word(OPEN));
                printer.block(limits.trivia(), limits.lines(), limits.close());
            }
        }
    }

    private static void limitLine(LimitLine line, Printer printer) {
        switch (line) {
            case AtMost limit -> printer.line(limit.trivia(), new Line().word("at").word("most")
                    .word(limit.count().written()).word(limit.kind().words()));
            case StartWith start -> printer.line(start.trivia(), new Line().word("start").word("with")
                    .word(start.count().written()).word("at").word("once"));
            case BusyStatus busy -> printer.line(busy.trivia(), new Line().word("busy").word("when").word("status")
                    .word(busy.status().written()));
            case BlockedStatus blocked -> printer.line(blocked.trivia(), new Line().word("blocked").word("when")
                    .word("status").word(blocked.status().written()));
            case BlockedBody blocked -> printer.line(blocked.trivia(), new Line().word("blocked").word("when")
                    .word("body").word("under").word(blocked.kilobytes().written()).word("KB"));
        }
    }

    private static void headerLine(HeaderLine line, Printer printer) {
        printer.line(line.trivia(), new Line().word("header").name(line.name()).word(EQUALS).value(line.value()));
    }

    private static void request(Request request, Printer printer) {
        Value url = required(request.url(), "the URL of a request");
        printer.open(request.trivia(), parameters(new Line().word(request.method().name().toLowerCase(Locale.ROOT))
                .name(request.name()), request.parameters()).value(url).word(OPEN));
        List<Statement> statements = new ArrayList<>(request.lines());
        statements.addAll(request.steps());
        printer.block(request.trivia(), statements, request.close());
    }

    private static void feed(Feed feed, Printer printer) {
        Value url = required(feed.url(), "the URL of a feed");
        printer.open(feed.trivia(), parameters(new Line().word("feed").name(feed.name()), feed.parameters())
                .value(url).word(OPEN));
        // the request lines, the start, the steps, then the next and the stop
        List<Statement> statements = new ArrayList<>(feed.lines());
        feed.paging().stream().filter(Start.class::isInstance).forEach(statements::add);
        statements.addAll(feed.steps());
        feed.paging().stream().filter(line -> !(line instanceof Start)).forEach(statements::add);
        printer.block(feed.trivia(), statements, feed.close());
    }

    // the parameters of a function: (a, b) right after its name, nothing when it takes none
    private static Line parameters(Line line, List<Name> parameters) {
        if (parameters.isEmpty()) {
            return line;
        }
        line.tight("(");
        for (int i = 0; i < parameters.size(); i++) {
            if (i > 0) {
                line.tight(COMMA).name(parameters.get(i));
            } else {
                line.tight(parameters.get(i).written());
            }
        }
        return line.tight(")");
    }

    // the lines of a request, but the auth line, which auth prints; false for it
    private static boolean requestLine(RequestLine line, Printer printer) {
        switch (line) {
            case HeaderLine header -> headerLine(header, printer);
            case SignedBy signed -> printer.line(signed.trivia(), signer(new Line(), signed));
            case FetchWith fetch -> printer.line(fetch.trivia(), fetcher(new Line(), fetch));
            case Body body -> printer.line(body.trivia(), new Line().word("body")
                    .word(body.encoding().name().toLowerCase(Locale.ROOT)).value(body.value()));
            case Part part -> {
                Line text = new Line().word("part").name(part.name());
                if (part.file() != null) {
                    text.word("file").value(part.file());
                }
                text.word(EQUALS).value(part.value());
                if (part.charset() != null) {
                    text.word("charset").word(part.charset().written());
                }
                printer.line(part.trivia(), text);
            }
            case Retry retry -> printer.line(retry.trivia(), new Line().word("retry").word("while")
                    .word(retry.status().written()).word("every").word(retry.every().written()));
            case Accept accept -> accept(accept, printer);
            default -> {
                return false;
            }
        }
        return true;
    }

    private static void accept(Accept accept, Printer printer) {
        Line text = new Line().word("accept");
        for (int i = 0; i < accept.codes().size(); i++) {
            Code code = accept.codes().get(i);
            if (i > 0) {
                text.tight(COMMA);
            }
            text.word(code.from().written());
            if (code.to() != null) {
                text.tight("..").tight(code.to().written());
            }
        }
        if (accept.when() != null) {
            query(text.word("when"), accept.when()).word("is");
            for (int i = 0; i < accept.values().size(); i++) {
                if (i > 0) {
                    text.tight(COMMA);
                }
                text.word(accept.values().get(i).written());
            }
        }
        printer.line(accept.trivia(), text);
    }

    private static void feedLine(FeedLine line, Printer printer) {
        switch (line) {
            case Start start -> {
                Line text = new Line().word("start").name(start.name()).word(EQUALS);
                if (start.value() != null) {
                    text.value(start.value());
                } else {
                    query(text.word("get").value(required(start.url(), "the URL of a start")),
                            required(start.query(), "the query of a start"));
                }
                printer.line(start.trivia(), text);
            }
            case Next next -> printer.line(next.trivia(), next(next));
            case Stop stop -> printer.line(stop.trivia(), query(query(new Line().word("stop").word("when"),
                    stop.left()).word(stop.comparison().sign()), stop.right()));
        }
    }

    /**
     * A {@code next} line: {@code next name = query}, and {@code + n} or {@code - n}. It is a line of a feed, and of a
     * login's request, which {@code auth} prints.
     *
     * @param next the line
     * @return the line to print
     */
    public static Line next(Next next) {
        Line line = query(new Line().word("next").name(next.name()).word(EQUALS), next.query());
        if (next.offset() != null) {
            line.word(next.offset().minus() ? "-" : "+").word(next.offset().amount().written());
        }
        return line;
    }

    private static void step(Step step, Printer printer) {
        switch (step) {
            case Call call -> call(call, printer);
            case Items items -> {
                Query key = required(items.key(), "the key of an items block");
                printer.deeper();
                printer.open(items.trivia(), query(query(new Line().word("items"), items.split()).word("key"), key)
                        .word(OPEN));
                List<Statement> statements = new ArrayList<>(items.variables());
                statements.addAll(items.steps());
                printer.block(items.trivia(), statements, items.close());
                printer.shallower();
            }
            case Each each -> {
                printer.deeper();
                printer.open(each.trivia(), query(new Line().word("each"), each.query()).word(OPEN));
                printer.block(each.trivia(), each.steps(), each.close());
                printer.shallower();
            }
            case Store store -> store(store, printer);
            case Process process -> printer.line(process.trivia(), new Line().word("process")
                    .word(process.processor().written()).names("yields", process.yields()));
        }
    }

    /**
     * A call: with two or more arguments that are queries, each argument on a line of its own, and the
     * <code>)</code> on its own too.
     */
    private static void call(Call call, Printer printer) {
        Line text = new Line().word("call").name(call.function()).tight("(");
        List<Argument> arguments = call.arguments();
        boolean broken = arguments.stream().filter(argument -> argument.query() != null).count() > 1;
        for (int i = 0; i < arguments.size(); i++) {
            Argument argument = arguments.get(i);
            if (broken) {
                text.breakLine(printer.level() + 1).name(argument.name());
            } else if (i == 0) {
                text.tight(argument.name().text());
            } else {
                text.name(argument.name());
            }
            if (argument.query() != null) {
                query(text.word(EQUALS), argument.query());
            }
            if (i < arguments.size() - 1) {
                text.tight(COMMA);
            }
        }
        if (broken) {
            text.breakLine(printer.level());
        }
        printer.line(call.trivia(), text.tight(")"));
    }

    private static void store(Store store, Printer printer) {
        Line text = new Line().word("store");
        if (store.name() != null) {
            text.name(store.name());
        } else {
            text.value(required(store.value(), "the content key of a store"));
        }
        if (store.state() == null) {
            printer.line(store.trivia(), text);
            return;
        }
        printer.open(store.trivia(), text.word("with").word(OPEN));
        printer.block(store.trivia(), store.state().entries(), store.state().close());
    }

    // ---- what the other features write of api's words

    /**
     * A query: its terms, separated by {@code |}.
     *
     * @param line  the line it is added to
     * @param query the query
     * @return the line
     */
    public static Line query(Line line, Query query) {
        for (int i = 0; i < query.terms().size(); i++) {
            if (i > 0) {
                line.word("|");
            }
            term(line, query.terms().get(i));
        }
        return line;
    }

    private static void term(Line line, Term term) {
        switch (term) {
            case LanguageTerm language -> {
                line.name(language.language()).word(language.text().written());
                bindings(line, language.bindings());
            }
            case BodyTerm _ -> line.word("body");
            case JsonItemsTerm _ -> line.word("json-items");
            case XmlItemsTerm _ -> line.word("xml-items");
            case NameTerm name -> line.name(name.name());
            case LiteralTerm literal -> line.value(literal.value());
        }
    }

    private static void bindings(Line line, List<Binding> bindings) {
        if (bindings.isEmpty()) {
            return;
        }
        line.word("with").word(OPEN);
        for (int i = 0; i < bindings.size(); i++) {
            if (i > 0) {
                line.tight(COMMA);
            }
            Binding binding = bindings.get(i);
            line.name(binding.name());
            if (binding.variable() != null) {
                line.word(EQUALS).name(binding.variable());
            }
        }
        line.word("}");
    }

    /**
     * A signer, <code>signed by provider.signer(a = 'x', b)</code>: no space around the dot and in the parentheses,
     * one around each <code>=</code>.
     *
     * @param line   the line it is added to
     * @param signed the signer
     * @return the line
     */
    public static Line signer(Line line, SignedBy signed) {
        line.word("signed").word("by").name(signed.provider()).tight(".").tight(signed.signer().written()).tight("(");
        List<SignerArgument> arguments = signed.arguments();
        for (int i = 0; i < arguments.size(); i++) {
            named(line, i, arguments.get(i).name(), arguments.get(i).value());
        }
        return line.tight(")");
    }

    /**
     * A fetcher, <code>fetch with files(root = 'site')</code>: no space before and in the parentheses, one around
     * each <code>=</code>.
     *
     * @param line  the line it is added to
     * @param fetch the fetcher
     * @return the line
     */
    public static Line fetcher(Line line, FetchWith fetch) {
        line.word("fetch").word("with").name(fetch.fetcher()).tight("(");
        List<FetchOption> options = fetch.options();
        for (int i = 0; i < options.size(); i++) {
            named(line, i, options.get(i).name(), options.get(i).value());
        }
        return line.tight(")");
    }

    // the i-th of a signer's arguments or a fetcher's options: its name, and = its value when it has one
    private static void named(Line line, int i, Name name, CallArgument value) {
        if (i > 0) {
            line.tight(COMMA).name(name);
        } else {
            line.tight(name.written());
        }
        if (value != null) {
            line.word(EQUALS);
            switch (value) {
                case Name written -> line.name(written);
                case RawLiteral raw -> line.word(raw.written());
                case IntegerLiteral number -> line.word(number.written());
                case BooleanLiteral bool -> line.word(bool.written());
                case SettingValue setting -> line.word("setting").word(setting.name().written());
            }
        }
    }
}
