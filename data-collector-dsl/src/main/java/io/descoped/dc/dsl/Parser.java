package io.descoped.dc.dsl;

import io.descoped.dc.dsl.Token.Kind;
import io.descoped.dc.dsl.syntax.Accept;
import io.descoped.dc.dsl.syntax.Argument;
import io.descoped.dc.dsl.syntax.Audience;
import io.descoped.dc.dsl.syntax.Auth;
import io.descoped.dc.dsl.syntax.AuthRequest;
import io.descoped.dc.dsl.syntax.AuthStep;
import io.descoped.dc.dsl.syntax.Binding;
import io.descoped.dc.dsl.syntax.Body;
import io.descoped.dc.dsl.syntax.BodyEncoding;
import io.descoped.dc.dsl.syntax.BodyTerm;
import io.descoped.dc.dsl.syntax.BooleanLiteral;
import io.descoped.dc.dsl.syntax.Bundle;
import io.descoped.dc.dsl.syntax.Call;
import io.descoped.dc.dsl.syntax.CallArgument;
import io.descoped.dc.dsl.syntax.CallValue;
import io.descoped.dc.dsl.syntax.Certificate;
import io.descoped.dc.dsl.syntax.Claim;
import io.descoped.dc.dsl.syntax.Code;
import io.descoped.dc.dsl.syntax.Comment;
import io.descoped.dc.dsl.syntax.Comparison;
import io.descoped.dc.dsl.syntax.DurationLiteral;
import io.descoped.dc.dsl.syntax.Each;
import io.descoped.dc.dsl.syntax.Expires;
import io.descoped.dc.dsl.syntax.Feed;
import io.descoped.dc.dsl.syntax.FeedLine;
import io.descoped.dc.dsl.syntax.Function;
import io.descoped.dc.dsl.syntax.Header;
import io.descoped.dc.dsl.syntax.HeaderLine;
import io.descoped.dc.dsl.syntax.Identity;
import io.descoped.dc.dsl.syntax.InnerComment;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Issuer;
import io.descoped.dc.dsl.syntax.ItemVariable;
import io.descoped.dc.dsl.syntax.Items;
import io.descoped.dc.dsl.syntax.JsonItemsTerm;
import io.descoped.dc.dsl.syntax.JwtLine;
import io.descoped.dc.dsl.syntax.LanguageTerm;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.LiteralTerm;
import io.descoped.dc.dsl.syntax.Method;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.NameTerm;
import io.descoped.dc.dsl.syntax.Next;
import io.descoped.dc.dsl.syntax.Offset;
import io.descoped.dc.dsl.syntax.Parameter;
import io.descoped.dc.dsl.syntax.Part;
import io.descoped.dc.dsl.syntax.Placeholder;
import io.descoped.dc.dsl.syntax.Process;
import io.descoped.dc.dsl.syntax.Query;
import io.descoped.dc.dsl.syntax.RawLiteral;
import io.descoped.dc.dsl.syntax.Request;
import io.descoped.dc.dsl.syntax.RequestAuth;
import io.descoped.dc.dsl.syntax.RequestLine;
import io.descoped.dc.dsl.syntax.Retry;
import io.descoped.dc.dsl.syntax.Scope;
import io.descoped.dc.dsl.syntax.SettingValue;
import io.descoped.dc.dsl.syntax.Sign;
import io.descoped.dc.dsl.syntax.Source;
import io.descoped.dc.dsl.syntax.SourceLine;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Specification;
import io.descoped.dc.dsl.syntax.SpecificationFile;
import io.descoped.dc.dsl.syntax.Start;
import io.descoped.dc.dsl.syntax.State;
import io.descoped.dc.dsl.syntax.StateEntry;
import io.descoped.dc.dsl.syntax.Step;
import io.descoped.dc.dsl.syntax.Stop;
import io.descoped.dc.dsl.syntax.Store;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.StringPart;
import io.descoped.dc.dsl.syntax.Term;
import io.descoped.dc.dsl.syntax.TextPart;
import io.descoped.dc.dsl.syntax.TimeToLive;
import io.descoped.dc.dsl.syntax.Topic;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Value;
import io.descoped.dc.dsl.syntax.XmlItemsTerm;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Recursive descent over the tokens of the {@link Lexer}, one method for each production of the grammar. A word is a
 * keyword only where the grammar expects it, so every word can also be a name.
 * <p>
 * Recovery: a statement that fails is reported once and skipped to the next statement of its block (a word that
 * starts one, first on its line) or to the block's <code>}</code>; a function word first on its line, and not
 * followed by <code>=</code>, closes the open blocks, and a missing <code>}</code> is reported there. A mistake right
 * after a token the lexer reported is its consequence and is not reported, and only one mistake is reported at one
 * place.
 * <p>
 * Comments: each statement gets a {@link Sink} that takes its own tokens and so their comments; a statement nested
 * in it takes its own. The comments before the first token are the statement's leading ones, the comment after its
 * last token on the same line is its line end, and the others are inner comments, anchored to the token they follow.
 * The comments before a block's <code>}</code> belong to the block.
 */
final class Parser {

    private static final String SPECIFICATION = "specification";
    private static final String HEADER = "header";
    private static final String IDENTITY = "identity";
    private static final String AUTH = "auth";
    private static final String FEED = "feed";
    private static final String SOURCE = "source";
    private static final String CERTIFICATE = "certificate";
    private static final String START = "start";
    private static final String NEXT = "next";
    private static final String STOP = "stop";
    private static final String FOUND = ", found ";

    private static final Set<String> HEADERS = Set.of("topic", "parameter", SOURCE, IDENTITY, AUTH);
    private static final Set<String> SOURCE_LINES = Set.of(HEADER, CERTIFICATE);
    private static final Set<String> METHODS = Set.of("get", "post", "put", "delete");
    private static final Set<String> FUNCTIONS = Set.of("get", "post", "put", "delete", FEED);
    private static final Set<String> JWT_LINES = Set.of("bundle", "issuer", "audience", "scope", "ttl", "claim");
    private static final Set<String> REQUEST_LINES = Set.of(HEADER, AUTH, "body", "part", "retry", "accept");
    private static final Set<String> AUTH_REQUEST_LINES = Set.of(HEADER, "body", "part", "retry", "accept");
    private static final Set<String> FEED_LINES = Set.of(HEADER, AUTH, "retry", "accept");
    private static final Set<String> AUTH_STEPS = Set.of(NEXT, "expires");
    private static final Set<String> STEPS = Set.of("call", "items", "each", "store", "process");
    private static final Set<String> PAGING = Set.of(START, NEXT, STOP);
    private static final Set<String> KEYWORD_TERMS = Set.of("body", "json-items", "xml-items");
    private static final Set<String> LATER = Set.of("fetch", "delay", "backoff", "if", "else", "poll", "fragment",
            "use", "crawl");

    private static final Set<String> SPECIFICATION_STARTS = union(HEADERS, FUNCTIONS);
    private static final Set<String> REQUEST_STARTS = union(REQUEST_LINES, STEPS);
    private static final Set<String> FEED_STARTS = union(union(FEED_LINES, PAGING), STEPS);
    private static final Set<String> ITEMS_STARTS = union(STEPS, Set.of("var"));
    private static final Set<String> AUTH_STARTS = Set.of(HEADER);
    private static final Set<String> AUTH_REQUEST_STARTS = union(AUTH_REQUEST_LINES, AUTH_STEPS);
    private static final Set<String> ALL_STARTS = Stream.of(HEADERS, SOURCE_LINES, FUNCTIONS, JWT_LINES, REQUEST_LINES,
            STEPS, PAGING, AUTH_STEPS, LATER).flatMap(Set::stream).collect(Collectors.toUnmodifiableSet());
    // the words a name alone in a query cannot be: each starts a statement somewhere, so a query that is missing does
    // not take the word of the next statement
    private static final Set<String> NOT_A_NAME_TERM = union(ALL_STARTS, ITEMS_STARTS);

    private static final String A_FUNCTION = "a function (get, post, put, delete, feed)";
    private static final String A_STEP = "a step (call, items, each, store, process)";
    private static final String A_VALUE = "a value (a string, a whole number, true, false, setting '...' or a call)";
    private static final String TRUE = "true";
    private static final String FALSE = "false";
    private static final String OR_CLOSE = " or '}'";
    private static final String AFTER_EQUALS = " after '='";
    private static final String EQUALS_SIGN = "'='";
    private static final String EQUALS_AFTER = "'=' after the name of the ";
    private static final String TO_OPEN = "'{' to open the ";
    private static final String A_VARIABLE_AFTER = "a variable after '";
    private static final String THE_SPECIFICATION = "the specification";
    private static final String THE_LOGIN_REQUEST = "the request of the login";
    private static final String A_URL = "the URL (a string, a whole number, true, false, setting '...' or a call)";
    private static final String SETTING = "setting";
    // the stages of the lines of a feed, in the order the grammar gives them
    private static final int REQUEST_LINES_STAGE = 0;
    private static final int START_STAGE = 1;
    private static final int STEPS_STAGE = 2;
    private static final int NEXT_STAGE = 3;
    private static final int STOP_STAGE = 4;

    /** Thrown after a mistake is reported; the block loop that catches it skips the statement. */
    private static final class Failure extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Failure() {
            super(null, null, false, false);
        }
    }

    /** Takes the tokens of one statement, and so its comments. */
    private static final class Sink {
        private Leading leading = Leading.NONE;
        private boolean started;
        private int count;
        private final List<InnerComment> inner = new ArrayList<>();
        private Comment pending;

        void take(Token token, boolean withLeading) {
            if (!started) {
                started = true;
                leading = token.leading();
            } else {
                flush();
                if (withLeading) {
                    for (var comment : token.leading().comments()) {
                        inner.add(new InnerComment(count - 1, comment));
                    }
                }
            }
            pending = token.trailing();
            count++;
        }

        /** The comment after the last token taken becomes an inner comment: a token or a statement follows it. */
        void flush() {
            if (pending != null) {
                inner.add(new InnerComment(count - 1, pending));
                pending = null;
            }
        }

        Trivia trivia() {
            Trivia trivia = new Trivia(leading, inner, pending);
            pending = null;
            return trivia;
        }
    }

    /** The body of a statement, given its sink and its first token, which is taken. */
    @FunctionalInterface
    private interface StatementBody<T> {
        T parse(Sink sink, Token first);
    }

    /** The parse of one line of a block; it adds what it reads to the block's lists. */
    @FunctionalInterface
    private interface Line {
        void parse();
    }

    private final Lexer lexer;
    private final Reporter reporter;
    private final int length;
    private final Deque<Sink> sinks = new ArrayDeque<>();
    private Token current;
    private Token ahead;
    private Token previous;
    private long consumed;
    // the braces taken and not yet closed. Parentheses are not counted: a '(' that a statement leaves open must not
    // make the recovery take the '}' of the block around it
    private int unclosed;
    private int nesting;
    // the blocks of logins open around the parser: in one, a method word that a URL follows starts a request
    private int logins;
    // the '{' of the feed the parser is in, or null: in a block inside it, its next and stop lines close the block
    private Token feedOpen;
    private int lastReported = -1;

    Parser(Lexer lexer, Reporter reporter, int length) {
        this.lexer = lexer;
        this.reporter = reporter;
        this.length = length;
        this.current = lexer.next();
        this.sinks.push(new Sink());
    }

    // ---- tokens

    private Token peek() {
        if (reporter.full() && !current.is(Kind.END)) {
            // the limit of diagnostics is reached: the rest of the text is not read
            current = new Token(Kind.END, current.start(), current.start(), current.line(), current.column(), "",
                    true, false, Leading.NONE, null, null);
            ahead = null;
        }
        return current;
    }

    private Token peekSecond() {
        if (peek().is(Kind.END)) {
            return current;
        }
        if (ahead == null) {
            ahead = lexer.next();
        }
        return ahead;
    }

    private Token advance() {
        return advance(true);
    }

    private Token advance(boolean withLeading) {
        Token token = peek();
        if (token.is(Kind.END)) {
            return token;
        }
        sinks.element().take(token, withLeading);
        previous = token;
        consumed++;
        if (token.is(Kind.OPEN_BRACE)) {
            unclosed++;
        } else if (token.is(Kind.CLOSE_BRACE)) {
            unclosed--;
        }
        current = ahead != null ? ahead : lexer.next();
        ahead = null;
        return token;
    }

    private boolean isWord(String word) {
        return peek().isWord(word);
    }

    private boolean isWordIn(Set<String> words) {
        return peek().is(Kind.WORD) && words.contains(current.text());
    }

    private boolean is(Kind kind) {
        return peek().is(kind);
    }

    private Span span(Token first) {
        int end = previous == null ? first.end() : Math.max(first.end(), previous.end());
        return new Span(first.start(), end, first.line(), first.column());
    }

    // ---- statements and their comments

    private <T> T statement(StatementBody<T> body) {
        Sink parent = sinks.element();
        parent.flush();
        Sink sink = new Sink();
        sinks.push(sink);
        try {
            return body.parse(sink, advance());
        } finally {
            sinks.remove(sink);
        }
    }

    // ---- mistakes

    private static String describe(Token token) {
        return switch (token.kind()) {
            case WORD -> "'" + Reporter.shown(token.text()) + "'";
            case NUMBER -> "the number " + Reporter.shown(token.text());
            case DURATION -> "the duration " + Reporter.shown(token.text());
            case STRING -> "a string";
            case RAW -> "a query literal";
            case END -> "the end of the file";
            default -> "'" + token.text() + "'";
        };
    }

    private void report(String code, Token at, String message) {
        // one mistake at one place; a mistake in or right after a token the lexer reported is its consequence
        boolean afterBroken = at == current && previous != null && previous.broken();
        if (at.start() == lastReported || at.broken() || afterBroken) {
            return;
        }
        lastReported = at.start();
        reporter.error(code, at.start(), at.end(), at.line(), at.column(), message);
    }

    private Failure fail(String expected) {
        report(SyntaxCodes.EXPECTED, peek(), "expected " + expected + FOUND + describe(peek()));
        return new Failure();
    }

    private void outOfOrder(String belongs) {
        report(SyntaxCodes.OUT_OF_ORDER, peek(), "'" + peek().text() + "' belongs " + belongs);
    }

    private Token expect(Kind kind, String expected) {
        if (!is(kind)) {
            throw fail(expected);
        }
        return advance();
    }

    private void expectWord(String word, String after) {
        if (!isWord(word)) {
            throw fail("'" + word + "' " + after);
        }
        advance();
    }

    // ---- blocks and recovery

    /** Opens a block; a missing '{' before a token first on its line is reported and taken as written. */
    private Token openBlock(String expected) {
        if (is(Kind.OPEN_BRACE)) {
            return advance();
        }
        if (peek().firstOnLine()) {
            fail(expected);
            return previous;
        }
        throw fail(expected);
    }

    /** After a mistake before a block: skips to its '{', unless a statement or the end of a block comes first. */
    private Token skipToOpen(Failure failure) {
        while (true) {
            Token token = peek();
            if (token.is(Kind.OPEN_BRACE)) {
                return advance();
            }
            if (token.is(Kind.END) || token.is(Kind.CLOSE_BRACE) || (token.firstOnLine() && token.is(Kind.WORD)
                    && ALL_STARTS.contains(token.text()))) {
                throw failure;
            }
            advance();
        }
    }

    /**
     * The lines of a block, up to its '}', each parsed by line; a line that fails is skipped to the next line that
     * starts with a word of starts, or a function word, first on its line, or to the block's '}'.
     */
    private void lines(Token open, String what, Predicate<Token> starts, boolean statements, Line line) {
        while (!blockEnds(open, what)) {
            long start = consumed;
            int depth = unclosed;
            try {
                if (statements && isWordIn(LATER)) {
                    report(SyntaxCodes.NOT_YET_SUPPORTED, peek(), "'" + peek().text() + "' is not yet supported:"
                            + " the word is kept for a later version of the language");
                    throw new Failure();
                }
                line.parse();
            } catch (Failure failure) {
                synchronize(start, Math.max(0, unclosed - depth), starts);
            }
        }
    }

    private static Predicate<Token> startsWith(Set<String> words) {
        return token -> token.is(Kind.WORD) && (words.contains(token.text()) || FUNCTIONS.contains(token.text())
                || LATER.contains(token.text()));
    }

    /**
     * Skips the rest of a statement that failed: opened is the braces it opened and did not close. A parenthesis is
     * skipped like any other token, so a missing ')' ends at the '}' of the block the statement is in. It stops at
     * that '}' or at a token first on its line that starts a line of the block (starts).
     */
    private void synchronize(long start, int opened, Predicate<Token> starts) {
        if (consumed == start) {
            advance();
        }
        int depth = opened;
        while (!is(Kind.END)) {
            Token token = peek();
            if (depth == 0 && (token.is(Kind.CLOSE_BRACE)
                    || (token.firstOnLine() && starts.test(token)))) {
                return;
            }
            if (token.is(Kind.OPEN_BRACE)) {
                depth++;
            } else if (token.is(Kind.CLOSE_BRACE)) {
                depth--;
            }
            advance();
        }
    }

    /**
     * At the end of a block: its '}', or a missing '}', reported when a function or the end of the file starts. A
     * function starts with a function word first on its line that '=' does not follow: <code>get = ...</code> is an
     * entry of a store's state. In a login, a method word that a value follows starts a request of
     * the login, which has no name, and closes a request of the login before it that misses its '}'. In a block inside
     * a feed, a <code>next</code> or <code>stop</code> line, which belongs to the feed, closes the block.
     */
    private boolean blockEnds(Token open, String what) {
        Token token = peek();
        if (token.is(Kind.CLOSE_BRACE)) {
            return true;
        }
        boolean function = token.firstOnLine() && token.is(Kind.WORD) && FUNCTIONS.contains(token.text())
                && !THE_SPECIFICATION.equals(what) && !peekSecond().is(Kind.EQUALS)
                && !(startsAuthRequest(token) && !THE_LOGIN_REQUEST.equals(what));
        boolean paging = feedOpen != null && open != feedOpen && token.firstOnLine() && token.is(Kind.WORD)
                && (NEXT.equals(token.text()) || STOP.equals(token.text())) && !peekSecond().is(Kind.EQUALS);
        if (token.is(Kind.END) || function || paging) {
            report(SyntaxCodes.UNCLOSED_BLOCK, token, "expected '}' to close " + what + " opened at " + open.line()
                    + ":" + open.column() + FOUND + describe(token));
            return true;
        }
        return false;
    }

    /** Takes the block's '}' and gives the comments before it; nothing when it is missing. */
    private Leading closeBlock(Sink sink) {
        if (!is(Kind.CLOSE_BRACE)) {
            return Leading.NONE;
        }
        sink.flush();
        Leading leading = current.leading();
        advance(false);
        return leading;
    }

    // in a login: a method word that a value, its URL, follows; a function has a name there
    private boolean startsAuthRequest(Token token) {
        if (logins == 0 || !METHODS.contains(token.text())) {
            return false;
        }
        Token second = peekSecond();
        return second.is(Kind.STRING) || second.is(Kind.NUMBER) || second.isWord(TRUE) || second.isWord(FALSE)
                || second.isWord(SETTING);
    }

    private static String named(String kind, Name name) {
        return name == null ? "the " + kind : "the " + kind + " '" + Reporter.shown(name.text()) + "'";
    }

    // ---- the file and the specification

    SpecificationFile file() {
        Specification specification = null;
        if (isWord(SPECIFICATION)) {
            try {
                specification = specification();
            } catch (Failure failure) {
                // reported; the specification could not be read
            }
            if (specification != null && !is(Kind.END)) {
                afterTheEnd();
            }
        } else {
            report(SyntaxCodes.EXPECTED, peek(), "expected 'specification' at the start of the file, found "
                    + describe(peek()));
        }
        Leading end = is(Kind.END) ? current.leading() : Leading.NONE;
        return new SpecificationFile(new Span(0, length, 1, 1), specification, end);
    }

    private void afterTheEnd() {
        if (isWord(SPECIFICATION)) {
            report(SyntaxCodes.SECOND_SPECIFICATION, peek(), "a file holds one specification; a second one starts"
                    + " here");
        } else {
            report(SyntaxCodes.AFTER_END, peek(), "expected the end of the file after the '}' that closes the"
                    + " specification, found " + describe(peek()));
        }
    }

    private Specification specification() {
        return statement((sink, first) -> {
            Name id = null;
            StringLiteral name = null;
            Token open;
            try {
                id = name("the id of the specification after 'specification'");
                name = string("the name of the specification (a string) after its id");
                open = openBlock(TO_OPEN + SPECIFICATION);
            } catch (Failure failure) {
                open = skipToOpen(failure);
            }
            List<Header> headers = new ArrayList<>();
            List<Function> functions = new ArrayList<>();
            lines(open, THE_SPECIFICATION, startsWith(SPECIFICATION_STARTS), true,
                    () -> specificationLine(headers, functions));
            if (functions.isEmpty()) {
                report(SyntaxCodes.EXPECTED, peek(), "expected " + A_FUNCTION + FOUND + describe(peek())
                        + ": a specification has at least one function");
            }
            Leading close = closeBlock(sink);
            return new Specification(span(first), sink.trivia(), id, name, headers, functions, close);
        });
    }

    private void specificationLine(List<Header> headers, List<Function> functions) {
        if (isWordIn(HEADERS)) {
            if (!functions.isEmpty()) {
                outOfOrder("before the first function");
            }
            headers.add(header());
        } else if (isWordIn(FUNCTIONS)) {
            functions.add(isWord(FEED) ? feed() : request());
        } else if (functions.isEmpty()) {
            throw fail("a header (topic, parameter, source, identity, auth) or " + A_FUNCTION);
        } else {
            throw fail(A_FUNCTION + OR_CLOSE);
        }
    }

    // ---- headers

    private Header header() {
        return switch (peek().text()) {
            case "topic" -> statement((sink, first) -> {
                StringLiteral topic = string("the topic (a string) after 'topic'");
                return new Topic(span(first), sink.trivia(), topic);
            });
            case "parameter" -> statement((sink, first) -> {
                Name name = name("the name of the parameter after 'parameter'");
                expect(Kind.EQUALS, EQUALS_AFTER + "parameter");
                Value value = value(A_VALUE + AFTER_EQUALS);
                return new Parameter(span(first), sink.trivia(), name, value);
            });
            case SOURCE -> source();
            case AUTH -> auth();
            default -> identity();
        };
    }

    // the source: its URL, and its block when it has one
    private Source source() {
        return statement((sink, first) -> {
            Value url = value(A_URL + " after 'source'");
            if (!is(Kind.OPEN_BRACE)) {
                return new Source(span(first), sink.trivia(), url, List.of(), null);
            }
            Token open = advance();
            List<SourceLine> lines = new ArrayList<>();
            lines(open, "the source", startsWith(SOURCE_LINES), true, () -> {
                if (isWord(HEADER)) {
                    lines.add(headerLine());
                } else if (isWord(CERTIFICATE)) {
                    lines.add(certificate());
                } else {
                    throw fail("header, certificate" + OR_CLOSE);
                }
            });
            Leading close = closeBlock(sink);
            return new Source(span(first), sink.trivia(), url, lines, close);
        });
    }

    private Certificate certificate() {
        return statement((sink, first) -> {
            StringLiteral bundle = string("the name of a certificate bundle (a string) after 'certificate'");
            return new Certificate(span(first), sink.trivia(), bundle);
        });
    }

    private HeaderLine headerLine() {
        return statement((sink, first) -> {
            Name name = stringOrName("the name of the header (a name or a string) after 'header'");
            expect(Kind.EQUALS, EQUALS_AFTER + HEADER);
            Value value = value(A_VALUE + AFTER_EQUALS);
            return new HeaderLine(span(first), sink.trivia(), name, value);
        });
    }

    private Identity identity() {
        return statement((sink, first) -> {
            Name name = null;
            Token open;
            try {
                name = name("the name of the identity after 'identity'");
                expectWord("jwt", "after the name of the identity");
                open = openBlock(TO_OPEN + IDENTITY);
            } catch (Failure failure) {
                open = skipToOpen(failure);
            }
            List<JwtLine> lines = new ArrayList<>();
            lines(open, named(IDENTITY, name), startsWith(JWT_LINES), true, () -> {
                if (!isWordIn(JWT_LINES)) {
                    throw fail("bundle, issuer, audience, scope, ttl, claim" + OR_CLOSE);
                }
                lines.add(jwtLine());
            });
            Leading close = closeBlock(sink);
            return new Identity(span(first), sink.trivia(), name, lines, close);
        });
    }

    private JwtLine jwtLine() {
        return statement((sink, first) -> switch (first.text()) {
            case "bundle" -> {
                StringLiteral bundle = string("the name of a certificate bundle (a string) after 'bundle'");
                yield new Bundle(span(first), sink.trivia(), bundle);
            }
            case "issuer" -> {
                Value value = value(A_VALUE + " after 'issuer'");
                yield new Issuer(span(first), sink.trivia(), value);
            }
            case "audience" -> {
                Value value = value(A_VALUE + " after 'audience'");
                yield new Audience(span(first), sink.trivia(), value);
            }
            case "scope" -> {
                Value value = value(A_VALUE + " after 'scope'");
                yield new Scope(span(first), sink.trivia(), value);
            }
            case "ttl" -> {
                Value value = value(A_VALUE + " after 'ttl'");
                yield new TimeToLive(span(first), sink.trivia(), value);
            }
            default -> {
                Name name = stringOrName("the name of the claim (a name or a string) after 'claim'");
                expect(Kind.EQUALS, EQUALS_AFTER + "claim");
                Value value = value(A_VALUE + AFTER_EQUALS);
                yield new Claim(span(first), sink.trivia(), name, value);
            }
        });
    }

    // ---- logins

    private Auth auth() {
        return statement((sink, first) -> {
            Name name = null;
            Token open;
            try {
                name = name("the name of the login after 'auth'");
                open = openBlock(TO_OPEN + "login");
            } catch (Failure failure) {
                open = skipToOpen(failure);
            }
            List<AuthRequest> requests = new ArrayList<>();
            List<HeaderLine> headers = new ArrayList<>();
            logins++;
            try {
                lines(open, named("login", name), startsWith(AUTH_STARTS), true, () -> authLine(requests, headers));
            } finally {
                logins--;
            }
            if (requests.isEmpty()) {
                report(SyntaxCodes.EXPECTED, peek(), "expected a request (get, post, put, delete) and its URL" + FOUND
                        + describe(peek()) + ": a login has at least one request");
            }
            Leading close = closeBlock(sink);
            return new Auth(span(first), sink.trivia(), name, requests, headers, close);
        });
    }

    private void authLine(List<AuthRequest> requests, List<HeaderLine> headers) {
        if (isWordIn(METHODS)) {
            if (!headers.isEmpty()) {
                outOfOrder("before the headers of the login");
            }
            requests.add(authRequest());
        } else if (isWord(HEADER)) {
            headers.add(headerLine());
        } else if (requests.isEmpty()) {
            throw fail("a request (get, post, put, delete) and its URL");
        } else {
            throw fail("a request (get, post, put, delete), header" + OR_CLOSE);
        }
    }

    private AuthRequest authRequest() {
        return statement((sink, first) -> {
            Method method = Method.valueOf(first.text().toUpperCase(Locale.ROOT));
            Value url = null;
            Token open;
            try {
                url = value(A_URL + " after '" + first.text() + "'");
                open = openBlock(TO_OPEN + "request");
            } catch (Failure failure) {
                open = skipToOpen(failure);
            }
            List<RequestLine> lines = new ArrayList<>();
            List<AuthStep> steps = new ArrayList<>();
            lines(open, THE_LOGIN_REQUEST, startsWith(AUTH_REQUEST_STARTS), true,
                    () -> authRequestLine(lines, steps));
            Leading close = closeBlock(sink);
            return new AuthRequest(span(first), sink.trivia(), method, url, lines, steps, close);
        });
    }

    private void authRequestLine(List<RequestLine> lines, List<AuthStep> steps) {
        if (isWordIn(AUTH_REQUEST_LINES)) {
            if (!steps.isEmpty()) {
                outOfOrder("before the next and expires lines of the request");
            }
            lines.add(requestLine());
        } else if (isWord(NEXT)) {
            steps.add(next());
        } else if (isWord("expires")) {
            steps.add(expires());
        } else if (steps.isEmpty()) {
            throw fail("a request line (header, body, part, retry, accept), next, expires" + OR_CLOSE);
        } else {
            throw fail("next, expires" + OR_CLOSE);
        }
    }

    private Expires expires() {
        return statement((sink, first) -> {
            expectWord("after", "after 'expires'");
            Query seconds = query("'after'");
            expectWord("seconds", "after the query of 'expires'");
            return new Expires(span(first), sink.trivia(), seconds);
        });
    }

    // ---- functions

    private Request request() {
        return statement((sink, first) -> {
            Method method = Method.valueOf(first.text().toUpperCase(Locale.ROOT));
            Name name = null;
            List<Name> parameters = List.of();
            Value url = null;
            Token open;
            try {
                name = name("the name of the function after '" + first.text() + "'");
                parameters = parameters();
                url = value(A_URL + afterName(parameters));
                open = openBlock(TO_OPEN + "request");
            } catch (Failure failure) {
                open = skipToOpen(failure);
            }
            List<RequestLine> lines = new ArrayList<>();
            List<Step> steps = new ArrayList<>();
            lines(open, named("request", name), startsWith(REQUEST_STARTS), true,
                    () -> requestBlockLine(lines, steps));
            Leading close = closeBlock(sink);
            return new Request(span(first), sink.trivia(), method, name, parameters, url, lines, steps, close);
        });
    }

    // the parameters of a function, in parentheses after its name: one or more names; none without parentheses
    private List<Name> parameters() {
        List<Name> parameters = new ArrayList<>();
        if (!is(Kind.OPEN_PAREN)) {
            return parameters;
        }
        advance();
        parameters.add(name("the name of a parameter after '('"));
        while (is(Kind.COMMA)) {
            advance();
            parameters.add(name("the name of a parameter after ','"));
        }
        expect(Kind.CLOSE_PAREN, "',' or ')' after a parameter");
        return parameters;
    }

    private static String afterName(List<Name> parameters) {
        return parameters.isEmpty() ? " after the name of the function" : " after the parameters of the function";
    }

    private void requestBlockLine(List<RequestLine> lines, List<Step> steps) {
        if (isWordIn(REQUEST_LINES)) {
            if (!steps.isEmpty()) {
                outOfOrder("before the steps of the request");
            }
            lines.add(requestLine());
        } else if (isWordIn(STEPS)) {
            steps.add(step());
        } else if (steps.isEmpty()) {
            throw fail("a request line (header, auth, body, part, retry, accept), " + A_STEP + OR_CLOSE);
        } else {
            throw fail(A_STEP + OR_CLOSE);
        }
    }

    private RequestLine requestLine() {
        return switch (peek().text()) {
            case HEADER -> headerLine();
            case AUTH -> statement((sink, first) -> {
                Name name = name("the name of a login after 'auth'");
                return new RequestAuth(span(first), sink.trivia(), name);
            });
            case "body" -> body();
            case "part" -> part();
            case "retry" -> retry();
            default -> accept();
        };
    }

    private Body body() {
        return statement((sink, first) -> {
            if (!isWord("form") && !isWord("text")) {
                throw fail("'form' or 'text' after 'body'");
            }
            BodyEncoding encoding = advance().text().equals("form") ? BodyEncoding.FORM : BodyEncoding.TEXT;
            Sign sign = null;
            // 'sign' and a '.' is a call of a function of the provider sign, not the signing of the body
            if (isWord("sign") && !peekSecond().is(Kind.DOT)) {
                Token signWord = advance();
                Name identity = name("the name of an identity after 'sign'");
                expectWord("as", "after the name of the identity");
                Name variable = name("the name of a variable after 'as'");
                sign = new Sign(span(signWord), identity, variable);
            }
            Value value = value("the body (" + A_VALUE.substring("a value (".length()));
            return new Body(span(first), sink.trivia(), encoding, sign, value);
        });
    }

    private Part part() {
        return statement((sink, first) -> {
            Name name = stringOrName("the name of the part (a name or a string) after 'part'");
            Value file = null;
            if (isWord("file")) {
                advance();
                file = value("the name of the file (" + A_VALUE.substring("a value (".length()) + " after 'file'");
            }
            expect(Kind.EQUALS, file == null ? EQUALS_AFTER + "part" : "'=' after the name of the file");
            Value value = value(A_VALUE + AFTER_EQUALS);
            StringLiteral charset = null;
            if (isWord("charset")) {
                advance();
                charset = string("the charset (a string) after 'charset'");
            }
            return new Part(span(first), sink.trivia(), name, file, value, charset);
        });
    }

    private Retry retry() {
        return statement((sink, first) -> {
            expectWord("while", "after 'retry'");
            IntegerLiteral status = number("a status code after 'while'");
            expectWord("every", "after the status code");
            Token every = expect(Kind.DURATION, "a duration, such as 15s, after 'every'");
            return new Retry(span(first), sink.trivia(), status, (DurationLiteral) every.value());
        });
    }

    private Accept accept() {
        return statement((sink, first) -> {
            List<Code> codes = new ArrayList<>();
            codes.add(code("a status code after 'accept'"));
            while (is(Kind.COMMA)) {
                advance();
                codes.add(code("a status code after ','"));
            }
            Query when = null;
            List<StringLiteral> values = new ArrayList<>();
            if (isWord("when")) {
                advance();
                when = query("'when'");
                expectWord("is", "after the query");
                values.add(string("a string after 'is'"));
                while (is(Kind.COMMA)) {
                    advance();
                    values.add(string("a string after ','"));
                }
            }
            return new Accept(span(first), sink.trivia(), codes, when, values);
        });
    }

    private Code code(String expected) {
        Token first = peek();
        IntegerLiteral from = number(expected);
        IntegerLiteral to = null;
        if (is(Kind.RANGE)) {
            advance();
            to = number("a status code after '..'");
        }
        return new Code(span(first), from, to);
    }

    private Feed feed() {
        return statement((sink, first) -> {
            Name name = null;
            List<Name> parameters = List.of();
            Value url = null;
            Token open;
            try {
                name = name("the name of the function after 'feed'");
                parameters = parameters();
                url = value(A_URL + afterName(parameters));
                open = openBlock(TO_OPEN + FEED);
            } catch (Failure failure) {
                open = skipToOpen(failure);
            }
            List<RequestLine> lines = new ArrayList<>();
            List<FeedLine> paging = new ArrayList<>();
            List<Step> steps = new ArrayList<>();
            int[] stage = {REQUEST_LINES_STAGE};
            Token outer = feedOpen;
            feedOpen = open;
            try {
                lines(open, named(FEED, name), startsWith(FEED_STARTS), true,
                        () -> feedBlockLine(lines, paging, steps, stage));
            } finally {
                feedOpen = outer;
            }
            Leading close = closeBlock(sink);
            return new Feed(span(first), sink.trivia(), name, parameters, url, lines, paging, steps, close);
        });
    }

    // a line of a feed: its request lines, its start, its steps, its next and its stop, in that order; a line out of
    // order is reported and read all the same
    private void feedBlockLine(List<RequestLine> lines, List<FeedLine> paging, List<Step> steps, int[] stage) {
        if (isWordIn(FEED_LINES)) {
            inStage(stage, REQUEST_LINES_STAGE, "before the start of the feed");
            lines.add(requestLine());
        } else if (isWord(START)) {
            inStage(stage, START_STAGE, "before the steps of the feed");
            paging.add(start());
        } else if (isWordIn(STEPS)) {
            inStage(stage, STEPS_STAGE, "before the next line of the feed");
            steps.add(step());
        } else if (isWord(NEXT)) {
            inStage(stage, NEXT_STAGE, "before the stop line of the feed");
            paging.add(next());
        } else if (isWord(STOP)) {
            inStage(stage, STOP_STAGE, "last in the feed");
            paging.add(stop());
        } else {
            throw fail(switch (stage[0]) {
                case REQUEST_LINES_STAGE -> "a request line (header, auth, retry, accept) or start";
                case START_STAGE, STEPS_STAGE -> A_STEP + ", next" + OR_CLOSE;
                case NEXT_STAGE -> "stop" + OR_CLOSE;
                default -> "'}' after the stop line, the last line of a feed";
            });
        }
    }

    // a line of a stage: out of order when a line of a later stage came before it
    private void inStage(int[] stage, int line, String belongs) {
        if (stage[0] > line) {
            outOfOrder(belongs);
        } else {
            stage[0] = line;
        }
    }

    private Start start() {
        return statement((sink, first) -> {
            Name name = name("the name of the paging value after 'start'");
            expect(Kind.EQUALS, EQUALS_AFTER + "paging value");
            // 'get' and a '.' is a call of a function of the provider get, not a request
            if (isWord("get") && !peekSecond().is(Kind.DOT)) {
                advance();
                Value url = value(A_URL + " after 'get'");
                Query query = query("the URL of the start");
                return new Start(span(first), sink.trivia(), name, null, url, query);
            }
            Value value = value(A_VALUE + " or get after '='");
            return new Start(span(first), sink.trivia(), name, value, null, null);
        });
    }

    private Stop stop() {
        return statement((sink, first) -> {
            expectWord("when", "after 'stop'");
            Query left = query("'when'");
            Comparison comparison = (is(Kind.EQUALS) || is(Kind.COMPARISON)) ? Comparison.of(peek().text()) : null;
            if (comparison == null) {
                throw fail("a comparison (=, !=, <, <=, >, >=) after the query");
            }
            advance();
            Query right = query("'" + comparison.sign() + "'");
            return new Stop(span(first), sink.trivia(), left, comparison, right);
        });
    }

    // ---- steps

    private Step step() {
        return switch (peek().text()) {
            case "call" -> call();
            case "items" -> items();
            case "each" -> each();
            case "store" -> store();
            default -> process();
        };
    }

    private Call call() {
        return statement((sink, first) -> {
            Name function = name("the name of the function after 'call'");
            expect(Kind.OPEN_PAREN, "'(' after the name of the function");
            List<Argument> arguments = new ArrayList<>();
            if (!is(Kind.CLOSE_PAREN)) {
                arguments.add(argument("an argument (name = query, or a name) or ')'"));
                while (is(Kind.COMMA)) {
                    advance();
                    arguments.add(argument("an argument (name = query, or a name) after ','"));
                }
            }
            expect(Kind.CLOSE_PAREN, "',' or ')' after an argument");
            return new Call(span(first), sink.trivia(), function, arguments);
        });
    }

    private Argument argument(String expected) {
        Token first = peek();
        Name name = name(expected);
        Query query = null;
        if (is(Kind.EQUALS)) {
            advance();
            query = query(EQUALS_SIGN);
        }
        return new Argument(span(first), name, query);
    }

    private Items items() {
        return statement((sink, first) -> nested(first, () -> itemsBlock(sink, first)));
    }

    /** A block of items or each, nested one more level; refused when it would nest deeper than the limit. */
    private <T> T nested(Token first, Supplier<T> block) {
        if (nesting == SpecificationParser.MAX_NESTING) {
            report(SyntaxCodes.TOO_DEEP, first, "blocks nest too deep here: at most "
                    + SpecificationParser.MAX_NESTING + " items and each blocks can be nested in one another");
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
            expectWord("key", "after the query of 'items'");
            key = query("'key'");
            open = openBlock(TO_OPEN + "items block");
        } catch (Failure failure) {
            open = skipToOpen(failure);
        }
        List<ItemVariable> variables = new ArrayList<>();
        List<Step> steps = new ArrayList<>();
        lines(open, "the items block", startsWith(ITEMS_STARTS), true, () -> itemsBlockLine(variables, steps));
        Leading close = closeBlock(sink);
        return new Items(span(first), sink.trivia(), split, key, variables, steps, close);
    }

    private void itemsBlockLine(List<ItemVariable> variables, List<Step> steps) {
        if (isWord("var")) {
            if (!steps.isEmpty()) {
                outOfOrder("before the steps of the items block");
            }
            variables.add(itemVariable());
        } else if (isWordIn(STEPS)) {
            steps.add(step());
        } else if (steps.isEmpty()) {
            throw fail("var, " + A_STEP + OR_CLOSE);
        } else {
            throw fail(A_STEP + OR_CLOSE);
        }
    }

    private ItemVariable itemVariable() {
        return statement((sink, first) -> {
            Name name = name("the name of the variable after 'var'");
            expect(Kind.EQUALS, EQUALS_AFTER + "variable");
            Query query = query(EQUALS_SIGN);
            return new ItemVariable(span(first), sink.trivia(), name, query);
        });
    }

    private Each each() {
        return statement((sink, first) -> nested(first, () -> eachBlock(sink, first)));
    }

    private Each eachBlock(Sink sink, Token first) {
        Query query = null;
        Token open;
        try {
            query = query("'each'");
            open = openBlock(TO_OPEN + "each block");
        } catch (Failure failure) {
            open = skipToOpen(failure);
        }
        List<Step> steps = new ArrayList<>();
        lines(open, "the each block", startsWith(STEPS), true, () -> {
            if (!isWordIn(STEPS)) {
                throw fail(A_STEP + OR_CLOSE);
            }
            steps.add(step());
        });
        Leading close = closeBlock(sink);
        return new Each(span(first), sink.trivia(), query, steps, close);
    }

    private Store store() {
        return statement((sink, first) -> {
            Name name = null;
            Value value = null;
            if (is(Kind.WORD) && !isWord(TRUE) && !isWord(FALSE) && !(isWord(SETTING) && peekSecond().is(Kind.RAW))
                    && !peekSecond().is(Kind.DOT)) {
                name = name("a content key");
            } else {
                value = value("a content key (a name, a string, a whole number, setting '...' or a call) after"
                        + " 'store'");
            }
            State state = isWord("with") ? state(sink) : null;
            return new Store(span(first), sink.trivia(), name, value, state);
        });
    }

    private State state(Sink sink) {
        Token with = advance();
        Token open = openBlock("'{' after 'with'");
        List<StateEntry> entries = new ArrayList<>();
        lines(open, "the with block", Parser::startsEntry, false, () -> {
            if (!startsEntry(peek())) {
                throw fail("the name of an entry (a name or a string)" + OR_CLOSE);
            }
            entries.add(stateEntry());
        });
        Leading close = closeBlock(sink);
        return new State(span(with), entries, close);
    }

    private static boolean startsEntry(Token token) {
        return token.is(Kind.WORD) || token.is(Kind.STRING);
    }

    private StateEntry stateEntry() {
        return statement((sink, first) -> {
            Name name = first.is(Kind.STRING) ? stringName(first) : nameOf(first);
            expect(Kind.EQUALS, "'=' after the name");
            Value value = value(A_VALUE + AFTER_EQUALS);
            return new StateEntry(span(first), sink.trivia(), name, value);
        });
    }

    private Next next() {
        return statement((sink, first) -> {
            Name name = name("the name of the value after 'next'");
            expect(Kind.EQUALS, EQUALS_AFTER + "value");
            Query query = query(EQUALS_SIGN);
            Offset offset = null;
            if (is(Kind.PLUS) || is(Kind.MINUS)) {
                Token sign = advance();
                if (is(Kind.NUMBER) && peek().text().startsWith("-")) {
                    throw fail("a whole number of 0 or more after '" + sign.text() + "'");
                }
                IntegerLiteral amount = number("a whole number after '" + sign.text() + "'");
                offset = new Offset(span(sign), sign.is(Kind.MINUS), amount);
            } else if (is(Kind.NUMBER) && peek().text().startsWith("-")) {
                throw fail("'+' or '-', a space and a whole number after the query");
            }
            return new Next(span(first), sink.trivia(), name, query, offset);
        });
    }

    private Process process() {
        return statement((sink, first) -> {
            StringLiteral processor = string("the name of a processor (a string) after 'process'");
            List<Name> yields = new ArrayList<>();
            if (isWord("yields")) {
                advance();
                yields.add(name(A_VARIABLE_AFTER + "yields'"));
                while (is(Kind.COMMA)) {
                    advance();
                    yields.add(name(A_VARIABLE_AFTER + ",'"));
                }
            }
            return new Process(span(first), sink.trivia(), processor, yields);
        });
    }

    // ---- queries

    private Query query(String after) {
        Token first = peek();
        if (first.is(Kind.NUMBER) || first.isWord(TRUE) || first.isWord(FALSE)) {
            // a whole number or a boolean is a query of its own, which gives itself
            Value literal = value(after);
            return new Query(span(first), List.of(new LiteralTerm(span(first), literal)));
        }
        List<Term> terms = new ArrayList<>();
        terms.add(term(after));
        while (is(Kind.PIPE)) {
            advance();
            terms.add(term("'|'"));
        }
        return new Query(span(first), terms);
    }

    private Term term(String after) {
        Token first = peek();
        if (isWordIn(KEYWORD_TERMS)) {
            advance();
            return switch (first.text()) {
                case "body" -> new BodyTerm(span(first));
                case "json-items" -> new JsonItemsTerm(span(first));
                default -> new XmlItemsTerm(span(first));
            };
        }
        if (first.is(Kind.WORD) && peekSecond().is(Kind.RAW)) {
            return languageTerm(first);
        }
        if (first.is(Kind.WORD) && !NOT_A_NAME_TERM.contains(first.text()) && !first.isWord(TRUE)
                && !first.isWord(FALSE)) {
            return new NameTerm(span(first), nameOf(advance()));
        }
        throw fail("a query after " + after + " (jq '...', xpath '...', regex '...', body, json-items, xml-items,"
                + " a name, a whole number, true or false)");
    }

    // whether a word is read alone in a query as a name: not a keyword term, and not a word that starts a statement
    static boolean isNameTerm(String word) {
        return !KEYWORD_TERMS.contains(word) && !NOT_A_NAME_TERM.contains(word) && !TRUE.equals(word)
                && !FALSE.equals(word);
    }

    private LanguageTerm languageTerm(Token first) {
        Name language = nameOf(advance());
        RawLiteral text = (RawLiteral) advance().value();
        List<Binding> bindings = new ArrayList<>();
        if (isWord("with")) {
            advance();
            expect(Kind.OPEN_BRACE, "'{' after 'with'");
            bindings.add(binding("the name of a variable to bind after '{'"));
            while (is(Kind.COMMA)) {
                advance();
                bindings.add(binding("the name of a variable to bind after ','"));
            }
            expect(Kind.CLOSE_BRACE, "',' or '}' after a binding");
        }
        return new LanguageTerm(span(first), language, text, bindings);
    }

    private Binding binding(String expected) {
        Token first = peek();
        Name name = name(expected);
        Name variable = null;
        if (is(Kind.EQUALS)) {
            advance();
            variable = name("a variable after '='");
        }
        return new Binding(span(first), name, variable);
    }

    // ---- leaves

    private static Name nameOf(Token token) {
        return new Name(token.span(), token.text());
    }

    private Name name(String expected) {
        return nameOf(expect(Kind.WORD, expected));
    }

    /** A name that another system reads (of a header, a claim, a part): a word, or a string of plain text. */
    private Name stringOrName(String expected) {
        return is(Kind.STRING) ? stringName(advance()) : name(expected);
    }

    /**
     * A name written as a string: plain text, which holds no placeholder, is not empty and holds no control character.
     * Its text is the text of the string, each placeholder in it as written.
     */
    private Name stringName(Token token) {
        StringLiteral string = (StringLiteral) token.value();
        StringBuilder text = new StringBuilder();
        boolean placeholder = false;
        for (StringPart part : string.parts()) {
            switch (part) {
                case TextPart textPart -> text.append(textPart.text());
                case Placeholder written -> {
                    placeholder = true;
                    text.append(written.written());
                }
            }
        }
        if (placeholder) {
            report(SyntaxCodes.PLACEHOLDER_IN_NAME, token, "a name written as a string is plain text and cannot hold"
                    + " a ${name}: write a $ before { as \\$");
        } else if (!Tokens.isStringName(text.toString())) {
            report(SyntaxCodes.INVALID_NAME, token, text.isEmpty() ? "a name written as a string cannot be empty"
                    : "a name written as a string cannot hold a control character, also not as an escape");
        }
        return new Name(token.span(), text.toString(), token.text());
    }

    private IntegerLiteral number(String expected) {
        return (IntegerLiteral) expect(Kind.NUMBER, expected).value();
    }

    private StringLiteral string(String expected) {
        return (StringLiteral) expect(Kind.STRING, expected).value();
    }

    // a string, a whole number, true or false, a setting, or a call of a function
    private Value value(String expected) {
        if (is(Kind.STRING) || is(Kind.NUMBER)) {
            return (Value) advance().value();
        }
        if (isWord(TRUE) || isWord(FALSE)) {
            Token word = advance();
            return new BooleanLiteral(word.span(), TRUE.equals(word.text()));
        }
        if (isWord(SETTING) && peekSecond().is(Kind.RAW)) {
            return setting();
        }
        if (is(Kind.WORD) && peekSecond().is(Kind.DOT)) {
            return callValue();
        }
        throw fail(expected);
    }

    private SettingValue setting() {
        Token word = advance();
        RawLiteral name = (RawLiteral) advance().value();
        return new SettingValue(span(word), name);
    }

    // provider.function(argument, ...): each argument a name, a raw literal, a whole number, true, false or a setting
    private CallValue callValue() {
        Token first = peek();
        Name provider = nameOf(advance());
        advance();
        Name function = name("the name of the function after '" + provider.text() + ".'");
        expect(Kind.OPEN_PAREN, "'(' after the name of the function");
        List<CallArgument> arguments = new ArrayList<>();
        if (!is(Kind.CLOSE_PAREN)) {
            arguments.add(callArgument());
            while (is(Kind.COMMA)) {
                advance();
                arguments.add(callArgument());
            }
        }
        expect(Kind.CLOSE_PAREN, "',' or ')' after an argument of the call");
        return new CallValue(span(first), provider, function, arguments);
    }

    private CallArgument callArgument() {
        if (is(Kind.RAW)) {
            return (RawLiteral) advance().value();
        }
        if (is(Kind.NUMBER)) {
            return (IntegerLiteral) advance().value();
        }
        if (isWord(TRUE) || isWord(FALSE)) {
            Token word = advance();
            return new BooleanLiteral(word.span(), TRUE.equals(word.text()));
        }
        if (isWord(SETTING) && peekSecond().is(Kind.RAW)) {
            return setting();
        }
        if (is(Kind.WORD)) {
            return nameOf(advance());
        }
        throw fail("an argument of the call (a name, '...', a whole number, true, false or setting '...')");
    }

    private static Set<String> union(Set<String> first, Set<String> second) {
        return Stream.concat(first.stream(), second.stream()).collect(Collectors.toUnmodifiableSet());
    }
}
