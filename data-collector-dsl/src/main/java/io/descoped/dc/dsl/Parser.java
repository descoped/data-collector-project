package io.descoped.dc.dsl;

import io.descoped.dc.dsl.Token.Kind;
import io.descoped.dc.dsl.language.ApiFeature;
import io.descoped.dc.dsl.language.AuthFeature;
import io.descoped.dc.dsl.language.Block;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.CrawlFeature;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.JourneyFeature;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.language.SpecCodes;
import io.descoped.dc.dsl.language.Word;
import io.descoped.dc.dsl.syntax.BooleanLiteral;
import io.descoped.dc.dsl.syntax.CallArgument;
import io.descoped.dc.dsl.syntax.CallValue;
import io.descoped.dc.dsl.syntax.Comment;
import io.descoped.dc.dsl.syntax.FeatureUse;
import io.descoped.dc.dsl.syntax.Function;
import io.descoped.dc.dsl.syntax.Header;
import io.descoped.dc.dsl.syntax.InnerComment;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Parameter;
import io.descoped.dc.dsl.syntax.Placeholder;
import io.descoped.dc.dsl.syntax.RawLiteral;
import io.descoped.dc.dsl.syntax.SecretValue;
import io.descoped.dc.dsl.syntax.SettingValue;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Specification;
import io.descoped.dc.dsl.syntax.SpecificationFile;
import io.descoped.dc.dsl.syntax.Statement;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.StringPart;
import io.descoped.dc.dsl.syntax.TextPart;
import io.descoped.dc.dsl.syntax.Topic;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Uses;
import io.descoped.dc.dsl.syntax.Value;
import io.descoped.dc.dsl.syntax.VersionLiteral;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * The parser of the core: recursive descent over the tokens of the {@link Lexer}. It reads the file, the
 * specification, its {@code uses} line, the core's words and values, and gives every other line of a block to the
 * grammar of the feature that owns its word, as the tables of the features ({@link Language}) say: where a word
 * stands, its section of the block, whether it repeats, what it excludes, and whether the block must have it. A word
 * is a keyword only where the grammar expects it, so every word can also be a name.
 * <p>
 * Conformance: the first line of the specification names the features the text uses; a word, a query language or a
 * provider of functions of a feature it does not name is reported, once for each feature. Without a {@code uses} line
 * that is reported once, and no word is reported for it.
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

    static final Language LANGUAGE = Language.BUILT_IN;

    static final String TRUE = "true";
    static final String FALSE = "false";
    static final String SETTING = "setting";
    static final String SECRET = "secret";
    static final String FOUND = ", found ";
    static final String OR_CLOSE = " or '}'";
    static final String AFTER_EQUALS = " after '='";
    static final String EQUALS_AFTER = "'=' after the name of the ";
    static final String TO_OPEN = "'{' to open the ";
    static final String A_VALUE = "a value (a string, a whole number, true, false, setting '...', secret '...' or a"
            + " call)";
    static final String THE_SPECIFICATION = "the specification";

    /** The words that start a function: first on its line, one closes the blocks open before it. */
    static final Set<String> FUNCTIONS = Set.copyOf(LANGUAGE.group(CoreFeature.SPECIFICATION,
            CoreFeature.FUNCTION_GROUP));
    /** The words kept for a later version. */
    static final Set<String> LATER = Set.copyOf(LANGUAGE.reserved());
    /** Every word that starts a line of a block, but the specification itself, and the words kept for later. */
    static final Set<String> ALL_STARTS = allStarts();
    // the words a name alone in a query cannot be: each starts a statement somewhere, so a query that is missing does
    // not take the word of the next statement
    private static final Set<String> NOT_A_NAME_TERM = ALL_STARTS;

    /** Thrown after a mistake is reported; the block loop that catches it skips the statement. */
    static final class Failure extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Failure() {
            super(null, null, false, false);
        }
    }

    /** Takes the tokens of one statement, and so its comments. */
    static final class Sink {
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
    interface StatementBody<T> {
        T parse(Sink sink, Token first);
    }

    /** The parse of one line of a block; it adds what it reads to the block's lists. */
    @FunctionalInterface
    interface Line {
        void parse();
    }

    /** The grammar of a feature: it parses the statement a word of the feature starts, the current token. */
    @FunctionalInterface
    interface Grammar {
        Statement statement(Word word);
    }

    /** What the lines of one block of words have shown so far: the section reached, the words seen, a failure. */
    final class BlockLines {
        private final Block block;
        private final String what;
        private final Map<String, Token> seen = new LinkedHashMap<>();
        private final Set<String> groups = new HashSet<>();
        private int section;
        private boolean failed;

        BlockLines(String block, String what) {
            this.block = LANGUAGE.block(block);
            this.what = what;
        }

        /** Checks a word's place against the lines before it: its section, a repeat, an excluded word. */
        void see(Word word, Token at) {
            if (word.order() < section) {
                report(SyntaxCodes.OUT_OF_ORDER, at, "'" + word.word() + "' belongs before "
                        + block.sections().get(word.order() + 1) + " of " + block.noun());
            } else {
                section = word.order();
            }
            Token before = seen.get(word.word());
            if (before != null && !word.repeats()) {
                report(SyntaxCodes.REPEATED, at, "a second '" + word.word() + "' in " + what + ", which has one at"
                        + " most; the first is at " + before.line() + ":" + before.column());
            }
            for (String excluded : word.excludes()) {
                Token other = seen.get(excluded);
                if (other != null) {
                    report(SyntaxCodes.EXCLUDED, at, "'" + word.word() + "' cannot stand with '" + excluded
                            + "' in " + what + "; '" + excluded + "' is at " + other.line() + ":" + other.column());
                }
            }
            seen.putIfAbsent(word.word(), at);
            groups.add(word.group());
        }

        /** What may stand next, from the section reached: the words grouped, then the block's '}'. */
        String expected() {
            List<String> parts = new ArrayList<>();
            Map<String, List<String>> bySectionAndGroup = new LinkedHashMap<>();
            // a word that stands once and is written is not offered again
            LANGUAGE.words(block.name()).stream().filter(word -> word.order() >= section)
                    .filter(word -> word.repeats() || !seen.containsKey(word.word()))
                    .sorted((a, b) -> Integer.compare(a.order(), b.order()))
                    .forEach(word -> bySectionAndGroup.computeIfAbsent(word.order() + " " + word.group(),
                            key -> new ArrayList<>()).add(word.word()));
            bySectionAndGroup.forEach((key, words) -> {
                String group = key.substring(key.indexOf(' ') + 1);
                parts.add(words.size() == 1 ? words.getFirst()
                        : article(group) + " " + group + " (" + String.join(", ", words) + ")");
            });
            return String.join(", ", parts) + OR_CLOSE;
        }

        /** At the end of the block: what it must have and does not, unless a line of it failed. */
        void finish(Token first) {
            if (failed || first == null) {
                return;
            }
            List<String> missing = new ArrayList<>();
            for (Word word : LANGUAGE.words(block.name())) {
                // a text without its uses line is told so by its own code
                if (word.required() && !seen.containsKey(word.word()) && !word.word().equals(CoreFeature.USES)) {
                    missing.add("'" + word.word() + "'");
                }
            }
            if (block.atLeastOne() != null && !groups.contains(block.atLeastOne())) {
                missing.add(block.atLeastOne() + " ("
                        + String.join(", ", LANGUAGE.group(block.name(), block.atLeastOne())) + ")");
            }
            if (!missing.isEmpty()) {
                report(SyntaxCodes.MISSING, first, what + " has no " + joined(missing) + ", which it must have");
            }
        }
    }

    private final Lexer lexer;
    private final Reporter reporter;
    private final int length;
    private final Deque<Sink> sinks = new ArrayDeque<>();
    private final Map<String, Grammar> grammars = new LinkedHashMap<>();
    private final ApiGrammar api;
    private final AuthGrammar auth;
    private final CrawlGrammar crawl;
    private final JourneyGrammar journey;
    private Token current;
    private Token ahead;
    private Token previous;
    private long consumed;
    // the braces taken and not yet closed. Parentheses are not counted: a '(' that a statement leaves open must not
    // make the recovery take the '}' of the block around it
    private int unclosed;
    private int lastReported = -1;
    // conformance: the features the uses line names, once it is read; null without one, which is reported once
    private Set<String> used;
    private final Set<String> reportedFeatures = new HashSet<>();

    Parser(Lexer lexer, Reporter reporter, int length) {
        this.lexer = lexer;
        this.reporter = reporter;
        this.length = length;
        this.current = lexer.next();
        this.sinks.push(new Sink());
        this.api = new ApiGrammar(this);
        this.auth = new AuthGrammar(this, api);
        this.crawl = new CrawlGrammar(this, api);
        this.journey = new JourneyGrammar(this, api);
        grammars.put(CoreFeature.NAME, this::coreStatement);
        grammars.put(ApiFeature.NAME, api::statement);
        grammars.put(CrawlFeature.NAME, crawl::statement);
        grammars.put(JourneyFeature.NAME, journey::statement);
        grammars.put(AuthFeature.NAME, auth::statement);
    }

    private static Set<String> allStarts() {
        Set<String> words = new LinkedHashSet<>();
        for (Feature feature : LANGUAGE.features()) {
            for (Word word : feature.words()) {
                if (LANGUAGE.block(word.in()) != null && !word.in().equals(CoreFeature.FILE)) {
                    words.add(word.word());
                }
            }
        }
        words.addAll(LANGUAGE.reserved());
        return Set.copyOf(words);
    }

    static String article(String noun) {
        return "aeiou".indexOf(noun.charAt(0)) >= 0 ? "an" : "a";
    }

    private static String joined(List<String> items) {
        if (items.size() == 1) {
            return items.getFirst();
        }
        return String.join(", ", items.subList(0, items.size() - 1)) + " and " + items.getLast();
    }

    // ---- tokens

    Token peek() {
        if (reporter.full() && !current.is(Kind.END)) {
            // the limit of diagnostics is reached: the rest of the text is not read
            current = new Token(Kind.END, current.start(), current.start(), current.line(), current.column(), "",
                    true, false, Leading.NONE, null, null);
            ahead = null;
        }
        return current;
    }

    Token peekSecond() {
        if (peek().is(Kind.END)) {
            return current;
        }
        if (ahead == null) {
            ahead = lexer.next();
        }
        return ahead;
    }

    Token advance() {
        return advance(true);
    }

    Token advance(boolean withLeading) {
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

    Token previous() {
        return previous;
    }

    boolean isWord(String word) {
        return peek().isWord(word);
    }

    boolean isWordIn(Set<String> words) {
        return peek().is(Kind.WORD) && words.contains(current.text());
    }

    boolean is(Kind kind) {
        return peek().is(kind);
    }

    Span span(Token first) {
        int end = previous == null ? first.end() : Math.max(first.end(), previous.end());
        return new Span(first.start(), end, first.line(), first.column());
    }

    // ---- statements and their comments

    <T> T statement(StatementBody<T> body) {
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

    static String describe(Token token) {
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

    void report(String code, Token at, String message) {
        // one mistake at one place; a mistake in or right after a token the lexer reported is its consequence
        boolean afterBroken = at == current && previous != null && previous.broken();
        if (at.start() == lastReported || at.broken() || afterBroken) {
            return;
        }
        lastReported = at.start();
        reporter.error(code, at.start(), at.end(), at.line(), at.column(), message);
    }

    private void report(String code, Span at, String message) {
        if (at.start() == lastReported) {
            return;
        }
        lastReported = at.start();
        reporter.error(code, at.start(), at.end(), at.line(), at.column(), message);
    }

    Failure fail(String expected) {
        report(SyntaxCodes.EXPECTED, peek(), "expected " + expected + FOUND + describe(peek()));
        return new Failure();
    }

    Token expect(Kind kind, String expected) {
        if (!is(kind)) {
            throw fail(expected);
        }
        return advance();
    }

    void expectWord(String word, String after) {
        if (!isWord(word)) {
            throw fail("'" + word + "' " + after);
        }
        advance();
    }

    // ---- conformance

    /**
     * Whether a feature is named on the uses line: a word of a feature it does not name is reported, once for each
     * feature. The core is always used; without a uses line, which is reported, nothing is.
     */
    void conform(String feature, Span at, String what) {
        if (feature.equals(CoreFeature.NAME) || used == null || used.contains(feature)
                || !reportedFeatures.add(feature)) {
            return;
        }
        // a feature of the language's tables is named in its version; a plug-in's version is dc's to say
        String use = LANGUAGE.features().stream().filter(known -> known.name().equals(feature)).findFirst()
                .map(Feature::use).orElse(Reporter.shown(feature) + " 1");
        report(SpecCodes.NOT_IN_USES, at, what + " of the feature " + Reporter.shown(feature) + ", which the uses"
                + " line does not name: a text names every feature it uses there, such as uses " + use);
    }

    // ---- blocks and recovery

    /** Opens a block; a missing '{' before a token first on its line is reported and taken as written. */
    Token openBlock(String expected) {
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
    Token skipToOpen(Failure failure) {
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
     * The lines of a block of words, up to its '}': each line's word is looked up where it stands, checked against
     * the uses line and the lines before it, and given to the grammar of its feature; what that gives is added. At
     * the end, what the block must have and does not is reported. first is the token that started the statement of
     * the block, where that is reported.
     */
    void wordLines(Token open, Token first, String in, String what, Consumer<Statement> add) {
        BlockLines block = new BlockLines(in, what);
        lines(open, what, startsWith(in), true, block, () -> {
            Word word = is(Kind.WORD) ? LANGUAGE.word(in, peek().text()) : null;
            if (word == null) {
                throw fail(block.expected());
            }
            Token at = peek();
            conform(LANGUAGE.owner(word).name(), at.span(), "'" + word.word() + "' is a word");
            block.see(word, at);
            add.accept(grammars.get(LANGUAGE.owner(word).name()).statement(word));
        });
        block.finish(first);
    }

    /**
     * The lines of a block, up to its '}', each parsed by line; a line that fails is skipped to the next line that
     * starts with a word of starts, or a function word, first on its line, or to the block's '}'.
     */
    void lines(Token open, String what, Predicate<Token> starts, boolean statements, BlockLines block, Line line) {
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
            } catch (Failure _) {
                if (block != null) {
                    block.failed = true;
                }
                synchronize(start, Math.max(0, unclosed - depth), starts);
            }
        }
    }

    Predicate<Token> startsWith(String in) {
        Set<String> words = LANGUAGE.words(in).stream().map(Word::word).collect(Collectors.toUnmodifiableSet());
        return startsWith(words);
    }

    static Predicate<Token> startsWith(Set<String> words) {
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
     * entry of a store's state. The grammars of api and auth say where else a block ends ({@link ApiGrammar#closes},
     * {@link AuthGrammar#startsLoginRequestIn}).
     */
    private boolean blockEnds(Token open, String what) {
        Token token = peek();
        if (token.is(Kind.CLOSE_BRACE)) {
            return true;
        }
        boolean function = token.firstOnLine() && token.is(Kind.WORD) && FUNCTIONS.contains(token.text())
                && !THE_SPECIFICATION.equals(what) && !peekSecond().is(Kind.EQUALS)
                && !auth.startsLoginRequestIn(token, what);
        if (token.is(Kind.END) || function || api.closes(open, token)) {
            report(SyntaxCodes.UNCLOSED_BLOCK, token, "expected '}' to close " + what + " opened at " + open.line()
                    + ":" + open.column() + FOUND + describe(token));
            return true;
        }
        return false;
    }

    /** Takes the block's '}' and gives the comments before it; nothing when it is missing. */
    Leading closeBlock(Sink sink) {
        if (!is(Kind.CLOSE_BRACE)) {
            return Leading.NONE;
        }
        sink.flush();
        Leading leading = current.leading();
        advance(false);
        return leading;
    }

    static String named(String kind, Name name) {
        return name == null ? "the " + kind : "the " + kind + " '" + Reporter.shown(name.text()) + "'";
    }

    // ---- the file and the specification

    SpecificationFile file() {
        Specification specification = null;
        if (isWord(CoreFeature.SPECIFICATION)) {
            try {
                specification = specification();
            } catch (Failure _) {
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
        if (isWord(CoreFeature.SPECIFICATION)) {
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
                open = openBlock(TO_OPEN + CoreFeature.SPECIFICATION);
            } catch (Failure failure) {
                open = skipToOpen(failure);
            }
            if (!isWord(CoreFeature.USES) && !is(Kind.CLOSE_BRACE) && !is(Kind.END)) {
                report(SpecCodes.MISSING_USES, peek(), "expected the uses line first in the specification, such as"
                        + " uses api 1, jq 1: a text names the features it uses, found " + describe(peek()));
            }
            Uses[] uses = new Uses[1];
            List<Header> headers = new ArrayList<>();
            List<Function> functions = new ArrayList<>();
            wordLines(open, first, CoreFeature.SPECIFICATION, THE_SPECIFICATION, statement -> {
                switch (statement) {
                    case Uses line -> {
                        if (uses[0] == null) {
                            uses[0] = line;
                        }
                    }
                    case Header header -> headers.add(header);
                    case Function function -> functions.add(function);
                    default -> throw new IllegalStateException("not a line of the specification: " + statement);
                }
            });
            Leading close = closeBlock(sink);
            return new Specification(span(first), sink.trivia(), id, name, uses[0], headers, functions, close);
        });
    }

    // ---- the words of the core

    private Statement coreStatement(Word word) {
        return switch (word.word()) {
            case CoreFeature.USES -> uses();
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
            default -> throw new IllegalStateException("not a statement of the core: " + word.word());
        };
    }

    // uses feature version, ...: read once, as the first line; the features it names are those the text uses
    private Uses uses() {
        boolean firstLine = previous != null && previous.is(Kind.OPEN_BRACE) && used == null;
        return statement((sink, first) -> {
            List<FeatureUse> features = new ArrayList<>();
            Set<String> names = new LinkedHashSet<>();
            features.add(featureUse("a feature and its version after 'uses', such as api 1", names));
            while (is(Kind.COMMA)) {
                advance();
                features.add(featureUse("a feature and its version after ','", names));
            }
            if (firstLine) {
                used = names;
            }
            return new Uses(span(first), sink.trivia(), features);
        });
    }

    private FeatureUse featureUse(String expected, Set<String> names) {
        Token first = peek();
        Name feature = name(expected);
        VersionLiteral version = version("the version of " + Reporter.shown(feature.text()) + ", such as 1 or"
                + " 1.2");
        if (feature.text().equals(CoreFeature.NAME)) {
            report(SpecCodes.CORE_NAMED, first, "the core is not named on the uses line: every text is the core");
        } else if (!names.add(feature.text())) {
            report(SpecCodes.DUPLICATE_FEATURE, first, "the feature " + Reporter.shown(feature.text()) + " is named"
                    + " twice on the uses line");
        }
        return new FeatureUse(span(first), feature, version);
    }

    // a major, and a '.' and a minor written right after it; each a whole number from 1 (a major) or 0 (a minor)
    private VersionLiteral version(String expected) {
        Token major = peek();
        if (!major.is(Kind.NUMBER) || major.text().startsWith("-")) {
            throw fail(expected);
        }
        advance();
        Token minor = null;
        if (is(Kind.DOT) && peek().start() == major.end() && peekSecond().is(Kind.NUMBER)
                && peekSecond().start() == peek().end() && !peekSecond().text().startsWith("-")) {
            advance();
            minor = advance();
        }
        long majorNumber = ((IntegerLiteral) major.value()).value();
        long minorNumber = minor == null ? 0 : ((IntegerLiteral) minor.value()).value();
        if (majorNumber < 1 || majorNumber > Integer.MAX_VALUE || minorNumber > Integer.MAX_VALUE) {
            report(SyntaxCodes.EXPECTED, major, "expected " + expected + ": a major is a whole number from 1"
                    + FOUND + describe(major));
            majorNumber = 1;
            minorNumber = 0;
        }
        Span span = span(major);
        return new VersionLiteral(span, minor == null ? major.text() : major.text() + "." + minor.text(),
                (int) majorNumber, (int) minorNumber);
    }

    // ---- leaves

    static Name nameOf(Token token) {
        return new Name(token.span(), token.text());
    }

    Name name(String expected) {
        return nameOf(expect(Kind.WORD, expected));
    }

    /** A name that another system reads (of a header, a claim, a part): a word, or a string of plain text. */
    Name stringOrName(String expected) {
        return is(Kind.STRING) ? stringName(advance()) : name(expected);
    }

    /**
     * A name written as a string: plain text, which holds no placeholder, is not empty and holds no control character.
     * Its text is the text of the string, each placeholder in it as written.
     */
    Name stringName(Token token) {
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

    IntegerLiteral number(String expected) {
        return (IntegerLiteral) expect(Kind.NUMBER, expected).value();
    }

    StringLiteral string(String expected) {
        return calls((StringLiteral) expect(Kind.STRING, expected).value());
    }

    // the calls in the placeholders of a string are calls of a provider of functions, a feature of its own
    private StringLiteral calls(StringLiteral string) {
        for (StringPart part : string.parts()) {
            if (part instanceof Placeholder placeholder && placeholder.call() != null) {
                conform(placeholder.call().provider().text(), placeholder.span(), "the call "
                        + Reporter.shown(placeholder.call().provider().text()) + "."
                        + Reporter.shown(placeholder.call().function().text()) + " is a call");
            }
        }
        return string;
    }

    // a string, a whole number, true or false, a setting, a secret, or a call of a function
    Value value(String expected) {
        if (is(Kind.STRING)) {
            return calls((StringLiteral) advance().value());
        }
        if (is(Kind.NUMBER)) {
            return (Value) advance().value();
        }
        if (isWord(TRUE) || isWord(FALSE)) {
            Token word = advance();
            return new BooleanLiteral(word.span(), TRUE.equals(word.text()));
        }
        if (isWord(SETTING) && peekSecond().is(Kind.RAW)) {
            return setting();
        }
        if (isWord(SECRET) && peekSecond().is(Kind.RAW)) {
            Token word = advance();
            RawLiteral name = (RawLiteral) advance().value();
            return new SecretValue(span(word), name);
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

    private static final String AN_ARGUMENT_OF_THE_CALL = "an argument of the call (a name, '...', a whole number,"
            + " true, false or setting '...')";

    // provider.function(argument, ...): each argument a name, a raw literal, a whole number, true, false or a setting
    private CallValue callValue() {
        Token first = peek();
        Name provider = nameOf(advance());
        conform(provider.text(), provider.span(), "the call " + Reporter.shown(provider.text()) + "."
                + Reporter.shown(peekSecond().text()) + " is a call");
        advance();
        Name function = name("the name of the function after '" + provider.text() + ".'");
        expect(Kind.OPEN_PAREN, "'(' after the name of the function");
        List<CallArgument> arguments = new ArrayList<>();
        if (!is(Kind.CLOSE_PAREN)) {
            arguments.add(callArgument(AN_ARGUMENT_OF_THE_CALL));
            while (is(Kind.COMMA)) {
                advance();
                arguments.add(callArgument(AN_ARGUMENT_OF_THE_CALL));
            }
        }
        expect(Kind.CLOSE_PAREN, "',' or ')' after an argument of the call");
        return new CallValue(span(first), provider, function, arguments);
    }

    // an argument of a call or of a signer: a name, a raw literal, a whole number, true, false or a setting
    CallArgument callArgument(String expected) {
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
        throw fail(expected);
    }

    // whether a word is read alone in a query as a name: not a term of a feature, and not a word that starts a
    // statement
    static boolean isNameTerm(String word) {
        return LANGUAGE.word(ApiFeature.QUERY, word) == null && !NOT_A_NAME_TERM.contains(word)
                && !TRUE.equals(word) && !FALSE.equals(word);
    }

    static boolean notANameTerm(String word) {
        return NOT_A_NAME_TERM.contains(word);
    }
}
