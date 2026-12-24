package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.core.Grammar;
import io.descoped.dc.dsl.core.Parser;
import io.descoped.dc.dsl.core.Parser.Failure;
import io.descoped.dc.dsl.core.Parser.Sink;
import io.descoped.dc.dsl.core.Reporter;
import io.descoped.dc.dsl.core.Token;
import io.descoped.dc.dsl.core.Token.Kind;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.SyntaxCodes;
import io.descoped.dc.dsl.language.Word;
import io.descoped.dc.dsl.syntax.CallArgument;
import io.descoped.dc.dsl.syntax.DurationLiteral;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.RawLiteral;
import io.descoped.dc.dsl.syntax.RequestLine;
import io.descoped.dc.dsl.syntax.Statement;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.Value;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * The grammar of the feature {@code api}: the parser of the core gives it each line whose word {@code api} owns
 * ({@link ApiFeature}), and it reads the statement and the blocks it opens, whose lines go back through the parser of
 * the core. It reads the queries too: a term that is a query language's word and its text belongs to that language's
 * feature, which the parser checks against the {@code uses} line. The blocks of a login by requests of {@code auth}
 * take {@code api}'s request words, which stay {@code api}'s: their lines come here as well.
 */
public final class ApiGrammar {

    private static final String HEADER = "header";
    private static final String FIXED = "fixed";
    private static final String ITEM = "item";
    private static final String SECONDS = "seconds";
    // the methods a cost line may hold for: a crawl asks with head besides a request's methods
    private static final List<String> COST_METHODS = List.of("get", "head", "post", "put", "delete");
    private static final String FEED = "feed";
    private static final String NEXT = "next";
    private static final String STOP = "stop";
    private static final String CARRY = "carry";
    private static final String RESTART = "restart";
    private static final String STEP = "step";
    private static final String EQUALS_SIGN = "'='";
    private static final String A_VARIABLE_AFTER = "a variable after '";
    /** What a message says is expected where a request or a source has its URL. */
    public static final String A_URL = "the URL (a string, a whole number, true, false, setting '...', secret '...' or"
            + " a call)";

    private final Parser p;
    private int nesting;
    // the '{' of the feed the parser is in, or null: in a block inside it, its next and stop lines close the block
    private Token feedOpen;

    /**
     * The grammar of api for a parser.
     *
     * @param parser the parser it reads through
     */
    ApiGrammar(Parser parser) {
        this.p = parser;
    }

    // what the parser is given: this grammar, as the core's seam
    Grammar asGrammar() {
        return new Grammar() {
            @Override
            public Statement statement(Word word) {
                return ApiGrammar.this.statement(word);
            }

            @Override
            public boolean closes(Token open, Token token) {
                return ApiGrammar.this.closes(open, token);
            }
        };
    }

    /**
     * The statement a word of api starts, where it stands.
     *
     * @param word the word, as the tables have it
     * @return the statement
     */
    public Statement statement(Word word) {
        return switch (word.in()) {
            case CoreFeature.SPECIFICATION -> switch (word.word()) {
                case ApiFeature.SOURCE -> source();
                case FEED -> feed();
                default -> request();
            };
            case ApiFeature.SOURCE -> switch (word.word()) {
                case HEADER -> headerLine();
                case ApiFeature.LIMITS -> limits();
                case ApiFeature.SIGNED -> signedBy();
                default -> certificate();
            };
            case ApiFeature.LIMITS -> switch (word.word()) {
                case ApiFeature.AT -> atMost();
                case ApiFeature.START -> startWith();
                case ApiFeature.BUSY -> busyStatus();
                case ApiFeature.BUDGET -> budget();
                case ApiFeature.COST -> cost();
                default -> blocked();
            };
            case ApiFeature.BUDGET -> ApiFeature.LEFT.equals(word.word()) ? leftFrom() : renewsFrom();
            case ApiFeature.FEED -> switch (word.word()) {
                case "start" -> start();
                case NEXT -> next();
                case STOP -> stop();
                case CARRY -> carry();
                case RESTART -> restart();
                default -> STEP.equals(word.group()) ? step() : requestLine();
            };
            case ApiFeature.ITEMS -> "var".equals(word.word()) ? itemVariable() : step();
            default -> switch (word.word()) {
                case NEXT -> next();
                case RESTART -> restart();
                default -> stepOrRequestLine(word);
            };
        };
    }

    // a step when the word belongs to the steps, else a line of a request
    private Statement stepOrRequestLine(Word word) {
        return STEP.equals(word.group()) ? step() : requestLine();
    }

    // ---- where a block ends besides its '}'

    /** In a block inside a feed, a next, stop, carry or restart line first on its line belongs to the feed, and
     * closes the block. */
    boolean closes(Token open, Token token) {
        return feedOpen != null && open != feedOpen && token.firstOnLine() && token.is(Kind.WORD)
                && (NEXT.equals(token.text()) || STOP.equals(token.text()) || CARRY.equals(token.text())
                || RESTART.equals(token.text()))
                && !p.peekSecond().is(Kind.EQUALS);
    }

    // ---- the headers of the specification

    // the source: its URL, and its block when it has one
    private Source source() {
        return p.statement((sink, first) -> {
            Value url = p.value(A_URL + " after 'source'");
            if (!p.is(Kind.OPEN_BRACE)) {
                return new Source(p.span(first), sink.trivia(), url, List.of(), null);
            }
            Token open = p.advance();
            List<SourceLine> lines = new ArrayList<>();
            p.wordLines(open, first, ApiFeature.SOURCE, "the source", line -> lines.add((SourceLine) line));
            Leading close = p.closeBlock(sink);
            return new Source(p.span(first), sink.trivia(), url, lines, close);
        });
    }

    private Certificate certificate() {
        return p.statement((sink, first) -> {
            StringLiteral bundle = p.string("the name of a certificate bundle (a string) after 'certificate'");
            return new Certificate(p.span(first), sink.trivia(), bundle);
        });
    }

    // the limits of the source, or the limits for another origin, each with a block
    private Limits limits() {
        return p.statement((sink, first) -> {
            boolean forOrigin = false;
            Value origin = null;
            Token open;
            try {
                if (p.isWord(ApiFeature.FOR)) {
                    p.advance();
                    forOrigin = true;
                    origin = p.value("an origin (a string, setting '...', secret '...' or a call) after 'for'");
                }
                open = p.openBlock(Parser.TO_OPEN + ApiFeature.LIMITS);
            } catch (Failure failure) {
                open = p.skipToOpen(failure);
            }
            List<LimitLine> lines = new ArrayList<>();
            p.wordLines(open, first, ApiFeature.LIMITS, "the limits", line -> lines.add((LimitLine) line));
            Leading close = p.closeBlock(sink);
            return new Limits(p.span(first), sink.trivia(), forOrigin, origin, lines, close);
        });
    }

    // start with n at once
    private StartWith startWith() {
        return p.statement((sink, first) -> {
            p.expectWord("with", "after 'start'");
            IntegerLiteral count = p.number("the concurrency (a whole number) after 'with'");
            p.expectWord("at", "after the concurrency");
            p.expectWord("once", "after 'at'");
            return new StartWith(p.span(first), sink.trivia(), count);
        });
    }

    // busy when status n
    private BusyStatus busyStatus() {
        return p.statement((sink, first) -> {
            p.expectWord("when", "after 'busy'");
            p.expectWord("status", "after 'when'");
            IntegerLiteral status = p.number("a status code (a whole number) after 'status'");
            return new BusyStatus(p.span(first), sink.trivia(), status);
        });
    }

    // blocked when status n, blocked when body under n KB
    private LimitLine blocked() {
        return p.statement((sink, first) -> {
            p.expectWord("when", "after 'blocked'");
            if (p.isWord("status")) {
                p.advance();
                IntegerLiteral status = p.number("a status code (a whole number) after 'status'");
                return new BlockedStatus(p.span(first), sink.trivia(), status);
            }
            if (!p.isWord("body")) {
                throw p.fail("'status' or 'body' after 'when'");
            }
            p.advance();
            p.expectWord("under", "after 'body'");
            IntegerLiteral size = p.number("a size (a whole number) after 'under'");
            p.expectWord("KB", "after the size");
            return new BlockedBody(p.span(first), sink.trivia(), size);
        });
    }

    // budget n per window [fixed] [{ ... }]
    private Budget budget() {
        return p.statement((sink, first) -> {
            IntegerLiteral units = p.number("the units of the budget (a whole number) after 'budget'");
            p.expectWord("per", "after the units of the budget");
            DurationLiteral window = (DurationLiteral) p.expect(Kind.DURATION, "a window, such as 1h, after 'per'")
                    .value();
            boolean fixed = false;
            if (p.isWord(FIXED)) {
                p.advance();
                fixed = true;
            }
            if (!p.is(Kind.OPEN_BRACE)) {
                return new Budget(p.span(first), sink.trivia(), units, window, fixed, List.of(), null);
            }
            Token open = p.advance();
            List<BudgetLine> lines = new ArrayList<>();
            p.wordLines(open, first, ApiFeature.BUDGET, "the budget", line -> lines.add((BudgetLine) line));
            Leading close = p.closeBlock(sink);
            return new Budget(p.span(first), sink.trivia(), units, window, fixed, lines, close);
        });
    }

    // cost n [plus m per item query | or header "name" | or query] [for [method] "path"]
    private Cost cost() {
        return p.statement((sink, first) -> {
            IntegerLiteral units = p.number("the units of the cost (a whole number) after 'cost'");
            CostAnswer answer = costAnswer();
            String method = null;
            StringLiteral path = null;
            if (p.isWord(ApiFeature.FOR)) {
                p.advance();
                if (p.is(Kind.WORD) && COST_METHODS.contains(p.peek().text())) {
                    method = p.advance().text();
                }
                path = p.string("a path (a string) after '" + (method == null ? ApiFeature.FOR : method) + "'");
            }
            return new Cost(p.span(first), sink.trivia(), units, answer, method, path);
        });
    }

    // what the answer of a cost does: units for each item and a query, a header, or a query; null for nothing
    private CostAnswer costAnswer() {
        if (p.isWord("plus")) {
            p.advance();
            IntegerLiteral perItem = p.number("the units of an item (a whole number) after 'plus'");
            p.expectWord("per", "after the units of an item");
            p.expectWord(ITEM, "after 'per'");
            return new CostAnswer.PerItem(perItem, query("'item'"));
        }
        if (!p.isWord("or")) {
            return null;
        }
        p.advance();
        if (p.isWord(HEADER) && p.peekSecond().is(Kind.STRING)) {
            p.advance();
            return new CostAnswer.ToldByHeader(p.string("the name of a header (a string) after 'header'"));
        }
        return new CostAnswer.ToldByQuery(query("'or'"));
    }

    // left from header "name" [item "item" key "key"]
    private LeftFrom leftFrom() {
        return p.statement((sink, first) -> {
            p.expectWord("from", "after 'left'");
            HeaderRead header = headerRead();
            return new LeftFrom(p.span(first), sink.trivia(), header);
        });
    }

    // renews from header "name" [item "item" key "key"] as seconds | epoch seconds | date
    private RenewsFrom renewsFrom() {
        return p.statement((sink, first) -> {
            p.expectWord("from", "after 'renews'");
            HeaderRead header = headerRead();
            p.expectWord("as", "after the header");
            RenewsForm form;
            if (p.isWord(SECONDS)) {
                p.advance();
                form = RenewsForm.SECONDS;
            } else if (p.isWord("epoch")) {
                p.advance();
                p.expectWord(SECONDS, "after 'epoch'");
                form = RenewsForm.EPOCH_SECONDS;
            } else if (p.isWord("date")) {
                p.advance();
                form = RenewsForm.DATE;
            } else {
                throw p.fail("'seconds', 'epoch seconds' or 'date' after 'as'");
            }
            return new RenewsFrom(p.span(first), sink.trivia(), header, form);
        });
    }

    // header "name" [item "item" key "key"]
    private HeaderRead headerRead() {
        Token first = p.peek();
        p.expectWord(HEADER, "after 'from'");
        StringLiteral name = p.string("the name of a header (a string) after 'header'");
        StringLiteral item = null;
        StringLiteral key = null;
        if (p.isWord(ITEM)) {
            p.advance();
            item = p.string("an item of the header (a string) after 'item'");
            p.expectWord("key", "after the item");
            key = p.string("a parameter of the item (a string) after 'key'");
        }
        return new HeaderRead(p.span(first), name, item, key);
    }

    // at most n at once, at most n per second, at most n per minute
    private AtMost atMost() {
        return p.statement((sink, first) -> {
            p.expectWord("most", "after 'at'");
            IntegerLiteral count = p.number("the maximum number of requests (a whole number) after 'most'");
            LimitKind kind;
            if (p.isWord("at")) {
                p.advance();
                p.expectWord("once", "after 'at'");
                kind = LimitKind.AT_ONCE;
            } else if (p.isWord("per")) {
                p.advance();
                if (p.isWord("second")) {
                    kind = LimitKind.PER_SECOND;
                } else if (p.isWord("minute")) {
                    kind = LimitKind.PER_MINUTE;
                } else {
                    throw p.fail("'second' or 'minute' after 'per'");
                }
                p.advance();
            } else {
                throw p.fail("'at once' or 'per' after the maximum number of requests");
            }
            return new AtMost(p.span(first), sink.trivia(), count, kind);
        });
    }

    private HeaderLine headerLine() {
        return p.statement((sink, first) -> {
            Name name = p.stringOrName("the name of the header (a name or a string) after 'header'");
            p.expect(Kind.EQUALS, Parser.EQUALS_AFTER + HEADER);
            Value value = p.value(Parser.A_VALUE + Parser.AFTER_EQUALS);
            return new HeaderLine(p.span(first), sink.trivia(), name, value);
        });
    }

    // ---- functions

    private Request request() {
        return p.statement((sink, first) -> {
            Method method = Method.valueOf(first.text().toUpperCase(Locale.ROOT));
            Name name = null;
            List<Name> parameters = List.of();
            Value url = null;
            Token open;
            try {
                name = p.name("the name of the function after '" + first.text() + "'");
                parameters = parameters();
                url = p.value(A_URL + afterName(parameters));
                open = p.openBlock(Parser.TO_OPEN + "request");
            } catch (Failure failure) {
                open = p.skipToOpen(failure);
            }
            List<RequestLine> lines = new ArrayList<>();
            List<Step> steps = new ArrayList<>();
            p.wordLines(open, first, ApiFeature.REQUEST, Parser.named("request", name), line -> {
                switch (line) {
                    case RequestLine requestLine -> lines.add(requestLine);
                    case Step step -> steps.add(step);
                    default -> throw new IllegalStateException("not a line of a request: " + line);
                }
            });
            Leading close = p.closeBlock(sink);
            return new Request(p.span(first), sink.trivia(), method, name, parameters, url, lines, steps, close);
        });
    }

    // the parameters of a function, in parentheses after its name: one or more names; none without parentheses
    private List<Name> parameters() {
        List<Name> parameters = new ArrayList<>();
        if (!p.is(Kind.OPEN_PAREN)) {
            return parameters;
        }
        p.advance();
        parameters.add(p.name("the name of a parameter after '('"));
        while (p.is(Kind.COMMA)) {
            p.advance();
            parameters.add(p.name("the name of a parameter after ','"));
        }
        p.expect(Kind.CLOSE_PAREN, "',' or ')' after a parameter");
        return parameters;
    }

    private static String afterName(List<Name> parameters) {
        return parameters.isEmpty() ? " after the name of the function" : " after the parameters of the function";
    }

    private RequestLine requestLine() {
        return switch (p.peek().text()) {
            case HEADER -> headerLine();
            case ApiFeature.SIGNED -> signedBy();
            case ApiFeature.FETCH -> fetchWith();
            case "body" -> body();
            case "part" -> part();
            case "retry" -> retry();
            default -> accept();
        };
    }

    // signed by provider.signer(name = argument, ...): the provider is a feature of its own, named on the uses line
    private SignedBy signedBy() {
        return p.statement((sink, first) -> {
            p.expectWord("by", "after 'signed'");
            Name provider = p.name("the name of a signer provider after 'by'");
            p.conform(provider.text(), provider.span(), "the signer " + Reporter.shown(provider.text()) + "."
                    + Reporter.shown(p.peekSecond().text()) + " is a signer");
            p.expect(Kind.DOT, "'.' after the name of the signer provider");
            Name signer = p.name("the name of the signer after '" + provider.text() + ".'");
            p.expect(Kind.OPEN_PAREN, "'(' after the name of the signer");
            List<SignerArgument> arguments = new ArrayList<>();
            if (!p.is(Kind.CLOSE_PAREN)) {
                arguments.add(signerArgument());
                while (p.is(Kind.COMMA)) {
                    p.advance();
                    arguments.add(signerArgument());
                }
            }
            p.expect(Kind.CLOSE_PAREN, "',' or ')' after an argument of the signer");
            return new SignedBy(p.span(first), sink.trivia(), provider, signer, arguments);
        });
    }

    // fetch with fetcher(name = value, ...): the fetcher is a feature of its own, named on the uses line; http, dc's
    // own, is part of api and never named, which the check says
    private FetchWith fetchWith() {
        return p.statement((sink, first) -> {
            p.expectWord("with", "after 'fetch'");
            Name fetcher = p.name("the name of a fetcher after 'with'");
            if (!ApiFeature.HTTP.equals(fetcher.text())) {
                p.conform(fetcher.text(), fetcher.span(), "the fetcher " + Reporter.shown(fetcher.text())
                        + " is a fetcher");
            }
            p.expect(Kind.OPEN_PAREN, "'(' after the name of the fetcher");
            List<FetchOption> options = new ArrayList<>();
            if (!p.is(Kind.CLOSE_PAREN)) {
                options.add(fetchOption());
                while (p.is(Kind.COMMA)) {
                    p.advance();
                    options.add(fetchOption());
                }
            }
            p.expect(Kind.CLOSE_PAREN, "',' or ')' after an option of the fetcher");
            return new FetchWith(p.span(first), sink.trivia(), fetcher, options);
        });
    }

    // name = value, or a name alone
    private FetchOption fetchOption() {
        Token first = p.peek();
        Name name = p.name("the name of an option of the fetcher");
        CallArgument value = null;
        if (p.is(Kind.EQUALS)) {
            p.advance();
            value = p.callArgument("an option of the fetcher (a name, '...', a whole number, true, false or"
                    + " setting '...')");
        }
        return new FetchOption(p.span(first), name, value);
    }

    // name = argument, or a name alone
    private SignerArgument signerArgument() {
        Token first = p.peek();
        Name name = p.name("the name of an argument of the signer");
        CallArgument value = null;
        if (p.is(Kind.EQUALS)) {
            p.advance();
            value = p.callArgument("an argument of the signer (a name, '...', a whole number, true, false or"
                    + " setting '...')");
        }
        return new SignerArgument(p.span(first), name, value);
    }

    private Body body() {
        return p.statement((sink, first) -> {
            if (!p.isWord("form") && !p.isWord("text")) {
                throw p.fail("'form' or 'text' after 'body'");
            }
            BodyEncoding encoding = p.advance().text().equals("form") ? BodyEncoding.FORM : BodyEncoding.TEXT;
            Value value = p.value("the body (" + Parser.A_VALUE.substring("a value (".length()));
            return new Body(p.span(first), sink.trivia(), encoding, value);
        });
    }

    private Part part() {
        return p.statement((sink, first) -> {
            Name name = p.stringOrName("the name of the part (a name or a string) after 'part'");
            Value file = null;
            if (p.isWord("file")) {
                p.advance();
                file = p.value("the name of the file (" + Parser.A_VALUE.substring("a value (".length())
                        + " after 'file'");
            }
            p.expect(Kind.EQUALS, file == null ? Parser.EQUALS_AFTER + "part" : "'=' after the name of the file");
            Value value = p.value(Parser.A_VALUE + Parser.AFTER_EQUALS);
            StringLiteral charset = null;
            if (p.isWord("charset")) {
                p.advance();
                charset = p.string("the charset (a string) after 'charset'");
            }
            return new Part(p.span(first), sink.trivia(), name, file, value, charset);
        });
    }

    private Retry retry() {
        return p.statement((sink, first) -> {
            p.expectWord("while", "after 'retry'");
            IntegerLiteral status = p.number("a status code after 'while'");
            p.expectWord("every", "after the status code");
            Token every = p.expect(Kind.DURATION, "a duration, such as 15s, after 'every'");
            return new Retry(p.span(first), sink.trivia(), status, (DurationLiteral) every.value());
        });
    }

    private Accept accept() {
        return p.statement((sink, first) -> {
            List<Code> codes = new ArrayList<>();
            codes.add(code("a status code after 'accept'"));
            while (p.is(Kind.COMMA)) {
                p.advance();
                codes.add(code("a status code after ','"));
            }
            Query when = null;
            List<StringLiteral> values = new ArrayList<>();
            if (p.isWord("when")) {
                p.advance();
                when = query("'when'");
                p.expectWord("is", "after the query");
                values.add(p.string("a string after 'is'"));
                while (p.is(Kind.COMMA)) {
                    p.advance();
                    values.add(p.string("a string after ','"));
                }
            }
            return new Accept(p.span(first), sink.trivia(), codes, when, values);
        });
    }

    private Code code(String expected) {
        Token first = p.peek();
        IntegerLiteral from = p.number(expected);
        IntegerLiteral to = null;
        if (p.is(Kind.RANGE)) {
            p.advance();
            to = p.number("a status code after '..'");
        }
        return new Code(p.span(first), from, to);
    }

    private Feed feed() {
        return p.statement((sink, first) -> {
            Name name = null;
            List<Name> parameters = List.of();
            Value url = null;
            Token open;
            try {
                name = p.name("the name of the function after 'feed'");
                parameters = parameters();
                url = p.value(A_URL + afterName(parameters));
                open = p.openBlock(Parser.TO_OPEN + FEED);
            } catch (Failure failure) {
                open = p.skipToOpen(failure);
            }
            List<RequestLine> lines = new ArrayList<>();
            List<FeedLine> paging = new ArrayList<>();
            List<Step> steps = new ArrayList<>();
            Token outer = feedOpen;
            feedOpen = open;
            try {
                p.wordLines(open, first, ApiFeature.FEED, Parser.named(FEED, name), line -> {
                    switch (line) {
                        case RequestLine requestLine -> lines.add(requestLine);
                        case FeedLine feedLine -> paging.add(feedLine);
                        case Step step -> steps.add(step);
                        default -> throw new IllegalStateException("not a line of a feed: " + line);
                    }
                });
            } finally {
                feedOpen = outer;
            }
            Leading close = p.closeBlock(sink);
            return new Feed(p.span(first), sink.trivia(), name, parameters, url, lines, paging, steps, close);
        });
    }

    private Start start() {
        return p.statement((sink, first) -> {
            Name name = p.name("the name of the paging value after 'start'");
            p.expect(Kind.EQUALS, Parser.EQUALS_AFTER + "paging value");
            // 'get' and a '.' is a call of a function of the provider get, not a request
            if (p.isWord("get") && !p.peekSecond().is(Kind.DOT)) {
                p.advance();
                Value url = p.value(A_URL + " after 'get'");
                Query query = query("the URL of the start");
                return new Start(p.span(first), sink.trivia(), name, null, url, query);
            }
            Value value = p.value(Parser.A_VALUE + " or get after '='");
            return new Start(p.span(first), sink.trivia(), name, value, null, null);
        });
    }

    private Stop stop() {
        return p.statement((sink, first) -> {
            p.expectWord("when", "after 'stop'");
            Query left = query("'when'");
            Comparison comparison = (p.is(Kind.EQUALS) || p.is(Kind.COMPARISON)) ? Comparison.of(p.peek().text())
                    : null;
            if (comparison == null) {
                throw p.fail("a comparison (=, !=, <, <=, >, >=) after the query");
            }
            p.advance();
            Query right = query("'" + comparison.sign() + "'");
            return new Stop(p.span(first), sink.trivia(), left, comparison, right);
        });
    }

    // carry name = query
    private Carry carry() {
        return p.statement((sink, first) -> {
            Name name = p.name("the name of the value after 'carry'");
            p.expect(Kind.EQUALS, Parser.EQUALS_AFTER + "value");
            if (p.isWord(ApiFeature.STARTED)) {
                return new Carry(p.span(first), sink.trivia(), name, null, started());
            }
            Query query = query(EQUALS_SIGN);
            return new Carry(p.span(first), sink.trivia(), name, query, null);
        });
    }

    // restart when status n, ...
    private Restart restart() {
        return p.statement((sink, first) -> {
            p.expectWord("when", "after 'restart'");
            p.expectWord("status", "after 'when'");
            List<IntegerLiteral> statuses = new ArrayList<>();
            statuses.add(p.number("a status code (a whole number) after 'status'"));
            while (p.is(Kind.COMMA)) {
                p.advance();
                statuses.add(p.number("a status code (a whole number) after ','"));
            }
            return new Restart(p.span(first), sink.trivia(), statuses);
        });
    }

    // started [minus duration] [as "pattern"] [in "zone"]
    private Started started() {
        Token at = p.advance();
        DurationLiteral minus = null;
        StringLiteral pattern = null;
        StringLiteral zone = null;
        if (p.isWord(ApiFeature.MINUS)) {
            p.advance();
            minus = (DurationLiteral) p.expect(Kind.DURATION, "the overlap, a duration such as 10m, after 'minus'")
                    .value();
        }
        if (p.isWord(ApiFeature.AS)) {
            p.advance();
            pattern = p.string("the pattern of the time (a string) after 'as'");
        }
        if (p.isWord(ApiFeature.IN)) {
            p.advance();
            zone = p.string("the zone of the time (a string) after 'in'");
        }
        return new Started(p.span(at), minus, pattern, zone);
    }

    // ---- steps

    private Step step() {
        return switch (p.peek().text()) {
            case "call" -> call();
            case ApiFeature.ITEMS -> items();
            case ApiFeature.EACH -> each();
            case "store" -> store();
            default -> process();
        };
    }

    private Call call() {
        return p.statement((sink, first) -> {
            Name function = p.name("the name of the function after 'call'");
            p.expect(Kind.OPEN_PAREN, "'(' after the name of the function");
            List<Argument> arguments = new ArrayList<>();
            if (!p.is(Kind.CLOSE_PAREN)) {
                arguments.add(argument("an argument (name = query, or a name) or ')'"));
                while (p.is(Kind.COMMA)) {
                    p.advance();
                    arguments.add(argument("an argument (name = query, or a name) after ','"));
                }
            }
            p.expect(Kind.CLOSE_PAREN, "',' or ')' after an argument");
            return new Call(p.span(first), sink.trivia(), function, arguments);
        });
    }

    private Argument argument(String expected) {
        Token first = p.peek();
        Name name = p.name(expected);
        Query query = null;
        if (p.is(Kind.EQUALS)) {
            p.advance();
            query = query(EQUALS_SIGN);
        }
        return new Argument(p.span(first), name, query);
    }

    private Items items() {
        return p.statement((sink, first) -> nested(first, () -> itemsBlock(sink, first)));
    }

    /** A block of items or each, nested one more level; refused when it would nest deeper than the limit. */
    private <T> T nested(Token first, Supplier<T> block) {
        if (nesting == Parser.MAX_NESTING) {
            p.report(SyntaxCodes.TOO_DEEP, first, "blocks nest too deep here: at most "
                    + Parser.MAX_NESTING + " items and each blocks can be nested in one another");
            throw new Failure();
        }
        nesting++;
        try {
            return block.get();
        } finally {
            nesting--;
        }
    }

    private Items itemsBlock(Sink sink, Token first) {
        Query split = null;
        Query key = null;
        Token open;
        try {
            split = query("'items'");
            p.expectWord("key", "after the query of 'items'");
            key = query("'key'");
            open = p.openBlock(Parser.TO_OPEN + "items block");
        } catch (Failure failure) {
            open = p.skipToOpen(failure);
        }
        List<ItemVariable> variables = new ArrayList<>();
        List<Step> steps = new ArrayList<>();
        p.wordLines(open, first, ApiFeature.ITEMS, "the items block", line -> {
            switch (line) {
                case ItemVariable variable -> variables.add(variable);
                case Step step -> steps.add(step);
                default -> throw new IllegalStateException("not a line of an items block: " + line);
            }
        });
        Leading close = p.closeBlock(sink);
        return new Items(p.span(first), sink.trivia(), split, key, variables, steps, close);
    }

    private ItemVariable itemVariable() {
        return p.statement((sink, first) -> {
            Name name = p.name("the name of the variable after 'var'");
            p.expect(Kind.EQUALS, Parser.EQUALS_AFTER + "variable");
            Query query = query(EQUALS_SIGN);
            return new ItemVariable(p.span(first), sink.trivia(), name, query);
        });
    }

    private Each each() {
        return p.statement((sink, first) -> nested(first, () -> eachBlock(sink, first)));
    }

    private Each eachBlock(Sink sink, Token first) {
        Query query = null;
        Token open;
        try {
            query = query("'each'");
            open = p.openBlock(Parser.TO_OPEN + "each block");
        } catch (Failure failure) {
            open = p.skipToOpen(failure);
        }
        List<Step> steps = new ArrayList<>();
        p.wordLines(open, first, ApiFeature.EACH, "the each block", line -> steps.add((Step) line));
        Leading close = p.closeBlock(sink);
        return new Each(p.span(first), sink.trivia(), query, steps, close);
    }

    private Store store() {
        return p.statement((sink, first) -> {
            Name name = null;
            Value value = null;
            if (p.is(Kind.WORD) && !p.isWord(Parser.TRUE) && !p.isWord(Parser.FALSE)
                    && !((p.isWord(Parser.SETTING) || p.isWord(Parser.SECRET)) && p.peekSecond().is(Kind.RAW))
                    && !p.peekSecond().is(Kind.DOT)) {
                name = p.name("a content key");
            } else {
                value = p.value("a content key (a name, a string, a whole number, setting '...', secret '...' or a call) after"
                        + " 'store'");
            }
            State state = p.isWord(ApiFeature.WITH) ? state(sink) : null;
            return new Store(p.span(first), sink.trivia(), name, value, state);
        });
    }

    private State state(Sink sink) {
        Token with = p.advance();
        Token open = p.openBlock("'{' after 'with'");
        List<StateEntry> entries = new ArrayList<>();
        p.lines(open, "the with block", ApiGrammar::startsEntry, false, null, () -> {
            if (!startsEntry(p.peek())) {
                throw p.fail("the name of an entry (a name or a string)" + Parser.OR_CLOSE);
            }
            entries.add(stateEntry());
        });
        Leading close = p.closeBlock(sink);
        return new State(p.span(with), entries, close);
    }

    private static boolean startsEntry(Token token) {
        return token.is(Kind.WORD) || token.is(Kind.STRING);
    }

    private StateEntry stateEntry() {
        return p.statement((sink, first) -> {
            Name name = first.is(Kind.STRING) ? p.stringName(first) : Parser.nameOf(first);
            p.expect(Kind.EQUALS, "'=' after the name");
            Value value = p.value(Parser.A_VALUE + Parser.AFTER_EQUALS);
            return new StateEntry(p.span(first), sink.trivia(), name, value);
        });
    }

    private Next next() {
        return p.statement((sink, first) -> {
            Name name = p.name("the name of the value after 'next'");
            p.expect(Kind.EQUALS, Parser.EQUALS_AFTER + "value");
            Query query = query(EQUALS_SIGN);
            Offset offset = null;
            if (p.is(Kind.PLUS) || p.is(Kind.MINUS)) {
                Token sign = p.advance();
                if (p.is(Kind.NUMBER) && p.peek().text().startsWith("-")) {
                    throw p.fail("a whole number of 0 or more after '" + sign.text() + "'");
                }
                IntegerLiteral amount = p.number("a whole number after '" + sign.text() + "'");
                offset = new Offset(p.span(sign), sign.is(Kind.MINUS), amount);
            } else if (p.is(Kind.NUMBER) && p.peek().text().startsWith("-")) {
                throw p.fail("'+' or '-', a space and a whole number after the query");
            }
            return new Next(p.span(first), sink.trivia(), name, query, offset);
        });
    }

    private Process process() {
        return p.statement((sink, first) -> {
            StringLiteral processor = p.string("the name of a processor (a string) after 'process'");
            List<Name> yields = new ArrayList<>();
            if (p.isWord("yields")) {
                p.advance();
                yields.add(p.name(A_VARIABLE_AFTER + "yields'"));
                while (p.is(Kind.COMMA)) {
                    p.advance();
                    yields.add(p.name(A_VARIABLE_AFTER + ",'"));
                }
            }
            return new Process(p.span(first), sink.trivia(), processor, yields);
        });
    }

    // ---- queries

    /**
     * A query: a pipeline of terms, or a whole number or a boolean alone, after the words it follows.
     *
     * @param after what the message says the query follows, such as {@code 'after'}
     * @return the query
     */
    public Query query(String after) {
        Token first = p.peek();
        if (first.is(Kind.NUMBER) || first.isWord(Parser.TRUE) || first.isWord(Parser.FALSE)) {
            // a whole number or a boolean is a query of its own, which gives itself
            Value literal = p.value(after);
            return new Query(p.span(first), List.of(new LiteralTerm(p.span(first), literal)));
        }
        List<Term> terms = new ArrayList<>();
        terms.add(term(after));
        while (p.is(Kind.PIPE)) {
            p.advance();
            terms.add(term("'|'"));
        }
        return new Query(p.span(first), terms);
    }

    private Term term(String after) {
        Token first = p.peek();
        Word word = first.is(Kind.WORD) ? p.language().word(ApiFeature.QUERY, first.text()) : null;
        // the name of a query language is a word of its own feature, which the term of a language reads below
        if (word != null && p.language().owner(word).kind() != Feature.Kind.QUERY_LANGUAGE) {
            p.conformWord(word, first.span());
            p.advance();
            return switch (first.text()) {
                case "body" -> new BodyTerm(p.span(first));
                case "json-items" -> new JsonItemsTerm(p.span(first));
                default -> new XmlItemsTerm(p.span(first));
            };
        }
        if (first.is(Kind.WORD) && p.peekSecond().is(Kind.RAW)) {
            return languageTerm(first);
        }
        if (first.is(Kind.WORD) && !p.notANameTerm(first.text()) && !first.isWord(Parser.TRUE)
                && !first.isWord(Parser.FALSE)) {
            return new NameTerm(p.span(first), Parser.nameOf(p.advance()));
        }
        throw p.fail("a query after " + after + " (jq '...', xpath '...', regex '...', body, json-items, xml-items,"
                + " a name, a whole number, true or false)");
    }

    // a query of a query language: its word, a feature of its own, and its text, with bindings when it has them
    private LanguageTerm languageTerm(Token first) {
        Name language = Parser.nameOf(p.advance());
        p.conform(language.text(), language.span(), "a query in " + Reporter.shown(language.text()) + " is a"
                + " query");
        RawLiteral text = (RawLiteral) p.advance().value();
        List<Binding> bindings = new ArrayList<>();
        if (p.isWord(ApiFeature.WITH)) {
            p.advance();
            p.expect(Kind.OPEN_BRACE, "'{' after 'with'");
            bindings.add(binding("the name of a variable to bind after '{'"));
            while (p.is(Kind.COMMA)) {
                p.advance();
                bindings.add(binding("the name of a variable to bind after ','"));
            }
            p.expect(Kind.CLOSE_BRACE, "',' or '}' after a binding");
        }
        return new LanguageTerm(p.span(first), language, text, bindings);
    }

    private Binding binding(String expected) {
        Token first = p.peek();
        Name name = p.name(expected);
        Name variable = null;
        if (p.is(Kind.EQUALS)) {
            p.advance();
            variable = p.name("a variable after '='");
        }
        return new Binding(p.span(first), name, variable);
    }
}
