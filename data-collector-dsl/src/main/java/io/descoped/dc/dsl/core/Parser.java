package io.descoped.dc.dsl.core;

import io.descoped.dc.dsl.core.Token.Kind;
import io.descoped.dc.dsl.language.Block;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.language.SpecCodes;
import io.descoped.dc.dsl.language.SyntaxCodes;
import io.descoped.dc.dsl.language.Version;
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
import io.descoped.dc.dsl.syntax.Tokens;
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
 * function provider of a feature it does not name is reported, once for each feature. Without a {@code uses} line
 * that is reported once, and no word is reported for it. A domain or a connector named in a version the language does
 * not read, and a word of a later minor of its feature than the line names, are reported.
 * <p>
 * A connector changes nothing in a text that does not name it: until the uses line names a connector in a version the
 * language reads, its name is no word that starts a function, closes a block or ends a query, and a line that starts
 * with it is reported ({@code spec.not-in-uses}) and skipped with its block. A line that starts with a feature the
 * uses line names and the language does not have is reported once ({@code spec.unknown-feature}) and skipped. The
 * words of a connector stand in its own blocks alone: there, they are read before a function word or a word kept for
 * later.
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
public final class Parser {

    /**
     * The most items and each blocks that can be nested in one another.
     */
    public static final int MAX_NESTING = 64;

    public static final String TRUE = "true";
    public static final String FALSE = "false";
    public static final String SETTING = "setting";
    public static final String SECRET = "secret";
    public static final String FOUND = ", found ";
    public static final String OR_CLOSE = " or '}'";
    public static final String AFTER_EQUALS = " after '='";
    public static final String EQUALS_AFTER = "'=' after the name of the ";
    public static final String TO_OPEN = "'{' to open the ";
    public static final String A_VALUE = "a value (a string, a whole number, true, false, setting '...', secret '...' or a"
            + " call)";
    public static final String THE_SPECIFICATION = "the specification";

    /** Thrown after a mistake is reported; the block loop that catches it skips the statement. */
    public static final class Failure extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public Failure() {
            super(null, null, false, false);
        }
    }

    /** Takes the tokens of one statement, and so its comments. */
    public static final class Sink {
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

        public Trivia trivia() {
            Trivia trivia = new Trivia(leading, inner, pending);
            pending = null;
            return trivia;
        }
    }

    /** The body of a statement, given its sink and its first token, which is taken. */
    @FunctionalInterface
    public interface StatementBody<T> {
        T parse(Sink sink, Token first);
    }

    /** The parse of one line of a block; it adds what it reads to the block's lists. */
    @FunctionalInterface
    public interface Line {
        void parse();
    }

    /** What the lines of one block of words have shown so far: the section reached, the words seen, a failure. */
    public final class BlockLines {
        private final Block block;
        private final String what;
        private final Map<String, Token> seen = new LinkedHashMap<>();
        private final Set<String> groups = new HashSet<>();
        private int section;
        private boolean failed;

        BlockLines(String block, String what) {
            this.block = language.block(block);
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
                    report(SyntaxCodes.EXCLUDED, at, "'" + word.word() + "' cannot be combined with '" + excluded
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
            language.words(block.name()).stream().filter(word -> word.order() >= section)
                    .filter(Parser.this::read)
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
            for (Word word : language.words(block.name())) {
                // a text without its uses line is told so by its own code
                if (word.required() && !seen.containsKey(word.word()) && !word.word().equals(CoreFeature.USES)) {
                    missing.add("'" + word.word() + "'");
                }
            }
            if (block.atLeastOne() != null && !groups.contains(block.atLeastOne())) {
                missing.add(block.atLeastOne() + " ("
                        + String.join(", ", language.group(block.name(), block.atLeastOne())) + ")");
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
    private final Language language;
    /**
     * The words that start a function: first on its line, one closes the blocks open before it. A connector's name
     * is one only once the uses line names the connector in a version the language reads.
     */
    private Set<String> functions;
    /** The words kept for a later version. */
    private final Set<String> later;
    /**
     * Every word that starts a line of a block, but the specification itself, and the words kept for later: the words
     * a name alone in a query cannot be, so that a query that is missing does not take the word of the next statement.
     * A connector's name is one only as a function word is.
     */
    private Set<String> allStarts;
    /** The connectors the uses line names in a version the language reads: the parser reads their words. */
    private final Set<String> connectors = new HashSet<>();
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
    // the version the uses line names of each feature
    private final Map<String, Version> asked = new LinkedHashMap<>();
    private final Set<String> reportedFeatures = new HashSet<>();

    /**
     * A parser of one text.
     *
     * @param lexer    the tokens of the text
     * @param reporter takes the mistakes
     * @param length   the length of the text
     * @param language the features whose words it reads
     * @param features the grammar of each feature of the language, by its name, made for this parser
     */
    public Parser(Lexer lexer, Reporter reporter, int length, Language language, Grammars features) {
        this.lexer = lexer;
        this.reporter = reporter;
        this.length = length;
        this.language = language;
        this.later = Set.copyOf(language.reserved());
        narrow();
        this.current = lexer.next();
        this.sinks.push(new Sink());
        grammars.put(CoreFeature.NAME, this::coreStatement);
        grammars.putAll(features.of(this));
    }

    // the function words and the words that start a line, of every feature but the connectors not read
    private void narrow() {
        Set<String> unread = new HashSet<>();
        for (Feature feature : language.features()) {
            if (feature.kind() == Feature.Kind.CONNECTOR && !connectors.contains(feature.name())) {
                unread.add(feature.name());
            }
        }
        Set<String> words = new HashSet<>(language.group(CoreFeature.SPECIFICATION, CoreFeature.FUNCTION_GROUP));
        words.removeAll(unread);
        functions = Set.copyOf(words);
        Set<String> starts = new HashSet<>(language.starts());
        starts.removeAll(unread);
        allStarts = Set.copyOf(starts);
    }

    /**
     * Whether the parser reads a word: a word of a connector only when the uses line names the connector in a version
     * the language reads, and every other word.
     *
     * @param word the word, as the language has it where it stands
     * @return {@code true} when it reads it
     */
    boolean read(Word word) {
        Feature owner = language.owner(word);
        return owner.kind() != Feature.Kind.CONNECTOR || connectors.contains(owner.name());
    }

    // whether a word stands in a block of a connector as a word of its own, which no other feature's word meets
    private boolean scoped(BlockLines block, String text) {
        if (block == null) {
            return false;
        }
        Feature owner = language.blockOwner(block.block.name());
        return owner != null && owner.kind() == Feature.Kind.CONNECTOR
                && language.word(block.block.name(), text) != null;
    }

    public static String article(String noun) {
        return "aeiou".indexOf(noun.charAt(0)) >= 0 ? "an" : "a";
    }

    private static String joined(List<String> items) {
        if (items.size() == 1) {
            return items.getFirst();
        }
        return String.join(", ", items.subList(0, items.size() - 1)) + " and " + items.getLast();
    }

    /**
     * The language whose words this parser reads.
     *
     * @return the language
     */
    public Language language() {
        return language;
    }

    // ---- tokens

    public Token peek() {
        if (reporter.full() && !current.is(Kind.END)) {
            // the limit of diagnostics is reached: the rest of the text is not read
            current = new Token(Kind.END, current.start(), current.start(), current.line(), current.column(), "",
                    true, false, Leading.NONE, null, null);
            ahead = null;
        }
        return current;
    }

    public Token peekSecond() {
        if (peek().is(Kind.END)) {
            return current;
        }
        if (ahead == null) {
            ahead = lexer.next();
        }
        return ahead;
    }

    public Token advance() {
        return advance(true);
    }

    public Token advance(boolean withLeading) {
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

    public Token previous() {
        return previous;
    }

    public boolean isWord(String word) {
        return peek().isWord(word);
    }

    public boolean isWordIn(Set<String> words) {
        return peek().is(Kind.WORD) && words.contains(current.text());
    }

    public boolean is(Kind kind) {
        return peek().is(kind);
    }

    public Span span(Token first) {
        int end = previous == null ? first.end() : Math.max(first.end(), previous.end());
        return new Span(first.start(), end, first.line(), first.column());
    }

    // ---- statements and their comments

    public <T> T statement(StatementBody<T> body) {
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

    public static String describe(Token token) {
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

    public void report(String code, Token at, String message) {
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

    public Failure fail(String expected) {
        report(SyntaxCodes.EXPECTED, peek(), "expected " + expected + FOUND + describe(peek()));
        return new Failure();
    }

    public Token expect(Kind kind, String expected) {
        if (!is(kind)) {
            throw fail(expected);
        }
        return advance();
    }

    public void expectWord(String word, String after) {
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
    public void conform(String feature, Span at, String what) {
        if (feature.equals(CoreFeature.NAME) || used == null || used.contains(feature)
                || !reportedFeatures.add(feature)) {
            return;
        }
        // a feature of the language's tables is named in its version; a plug-in's version is dc's to say
        Feature known = language.feature(feature);
        String use = known != null ? known.use() : Reporter.shown(feature) + " 1";
        report(SpecCodes.NOT_IN_USES, at, what + " of the feature " + Reporter.shown(feature) + ", which the uses"
                + " line does not name: a specification names every feature it uses there, such as uses " + use);
    }

    /**
     * Whether a word may stand where it is: its feature is named on the uses line ({@link #conform}), in a version
     * that has the word. A word of a later minor of its feature than the line names is reported: the text is not
     * written for the version it names.
     *
     * @param word the word, as the language has it where it stands
     * @param at   where it is
     */
    public void conformWord(Word word, Span at) {
        Feature owner = language.owner(word);
        conform(owner.name(), at, "'" + word.word() + "' is a keyword");
        Version version = asked.get(owner.name());
        if (version != null && version.major() == owner.version().major() && word.since() > version.minor()) {
            String since = new Version(version.major(), word.since()).written();
            report(SpecCodes.LATER_WORD, at, "'" + word.word() + "' is a keyword of " + owner.name() + " " + since
                    + ", and the uses line names " + owner.name() + " " + version.written() + ": name the version the"
                    + " specification is written for, such as uses " + owner.name() + " " + since);
        }
    }

    // ---- blocks and recovery

    /** Opens a block; a missing '{' before a token first on its line is reported and taken as written. */
    public Token openBlock(String expected) {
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
    public Token skipToOpen(Failure failure) {
        while (true) {
            Token token = peek();
            if (token.is(Kind.OPEN_BRACE)) {
                return advance();
            }
            if (token.is(Kind.END) || token.is(Kind.CLOSE_BRACE) || (token.firstOnLine() && token.is(Kind.WORD)
                    && allStarts.contains(token.text()))) {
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
    public void wordLines(Token open, Token first, String in, String what, Consumer<Statement> add) {
        BlockLines block = new BlockLines(in, what);
        lines(open, what, startsWith(in), true, block, () -> {
            Word word = is(Kind.WORD) ? language.word(in, peek().text()) : null;
            if (word == null) {
                unknownFeature(in);
                throw fail(block.expected());
            }
            Token at = peek();
            if (!read(word)) {
                // a connector the uses line does not name, or names in a version the language does not read: its
                // function is skipped with its block
                conformWord(word, at.span());
                throw new Failure();
            }
            conformWord(word, at.span());
            block.see(word, at);
            Grammar grammar = grammars.values().stream().filter(candidate -> candidate.takes(word)).findFirst()
                    .orElseGet(() -> grammars.get(language.owner(word).name()));
            add.accept(grammar.statement(word));
        });
        block.finish(first);
    }

    // a line of the specification that starts with a feature the uses line names and the language does not have, as a
    // connector's function does: reported once for each feature, and skipped with its block
    private void unknownFeature(String in) {
        Token token = peek();
        if (!in.equals(CoreFeature.SPECIFICATION) || !token.is(Kind.WORD) || !asked.containsKey(token.text())
                || language.feature(token.text()) != null || !peekSecond().is(Kind.WORD)) {
            return;
        }
        if (reportedFeatures.add(token.text())) {
            List<String> has = language.features().stream().filter(f -> f.kind() == Feature.Kind.CONNECTOR)
                    .map(Feature::use).toList();
            report(SpecCodes.UNKNOWN_FEATURE, token, "the uses line names the feature " + Reporter.shown(token.text())
                    + ", which the language does not have, so its lines are not parsed: it has "
                    + (has.isEmpty() ? "no connector" : "the connectors " + String.join(", ", has)));
        }
        throw new Failure();
    }

    /**
     * The lines of a block, up to its '}', each parsed by line; a line that fails is skipped to the next line that
     * starts with a word of starts, or a function word, first on its line, or to the block's '}'.
     */
    public void lines(Token open, String what, Predicate<Token> starts, boolean statements, BlockLines block, Line line) {
        while (!blockEnds(open, what, block)) {
            long start = consumed;
            int depth = unclosed;
            try {
                if (statements && isWordIn(later) && !scoped(block, peek().text())) {
                    report(SyntaxCodes.NOT_YET_SUPPORTED, peek(), "'" + peek().text() + "' is not yet supported:"
                            + " the keyword is reserved for a later version of the language");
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

    public Predicate<Token> startsWith(String in) {
        Set<String> words = language.words(in).stream().map(Word::word).collect(Collectors.toUnmodifiableSet());
        return startsWith(words);
    }

    public Predicate<Token> startsWith(Set<String> words) {
        return token -> token.is(Kind.WORD) && (words.contains(token.text()) || functions.contains(token.text())
                || later.contains(token.text()));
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
     * entry of a store's state. The grammars of the features say where else a block ends ({@link Grammar#closes},
     * {@link Grammar#continues}).
     */
    private boolean blockEnds(Token open, String what, BlockLines block) {
        Token token = peek();
        if (token.is(Kind.CLOSE_BRACE)) {
            return true;
        }
        boolean function = token.firstOnLine() && token.is(Kind.WORD) && functions.contains(token.text())
                && !THE_SPECIFICATION.equals(what) && !peekSecond().is(Kind.EQUALS) && !scoped(block, token.text())
                && grammars.values().stream().noneMatch(grammar -> grammar.continues(token, what));
        if (token.is(Kind.END) || function || grammars.values().stream().anyMatch(grammar -> grammar.closes(open,
                token))) {
            report(SyntaxCodes.UNCLOSED_BLOCK, token, "expected '}' to close " + what + " opened at " + open.line()
                    + ":" + open.column() + FOUND + describe(token));
            return true;
        }
        return false;
    }

    /** Takes the block's '}' and gives the comments before it; nothing when it is missing. */
    public Leading closeBlock(Sink sink) {
        if (!is(Kind.CLOSE_BRACE)) {
            return Leading.NONE;
        }
        sink.flush();
        Leading leading = current.leading();
        advance(false);
        return leading;
    }

    public static String named(String kind, Name name) {
        return name == null ? "the " + kind : "the " + kind + " '" + Reporter.shown(name.text()) + "'";
    }

    // ---- the file and the specification

    public SpecificationFile file() {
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
            report(SyntaxCodes.SECOND_SPECIFICATION, peek(), "a file contains one specification; a second one starts"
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
                        + " uses api 1, jq 1: a specification names the features it uses, found " + describe(peek()));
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
                for (FeatureUse use : features) {
                    String name = use.feature().text();
                    if (!name.equals(CoreFeature.NAME) && !asked.containsKey(name)) {
                        asked.put(name, new Version(use.version().major(), use.version().minor()));
                        readsVersion(use);
                    }
                }
                narrow();
            }
            return new Uses(span(first), sink.trivia(), features);
        });
    }

    // the version of a feature whose words the parser reads by their tables, a domain or a connector: the language's
    // version of it reads a text written for the version named, or the text is not read as written, and a connector's
    // words are not read at all; the version of a feature of another kind is checked where the feature is
    private void readsVersion(FeatureUse use) {
        Feature feature = language.feature(use.feature().text());
        Version version = asked.get(use.feature().text());
        if (feature == null || (feature.kind() != Feature.Kind.DOMAIN && feature.kind() != Feature.Kind.CONNECTOR)) {
            return;
        }
        if (feature.version().reads(version)) {
            if (feature.kind() == Feature.Kind.CONNECTOR) {
                connectors.add(feature.name());
            }
        } else {
            report(SpecCodes.UNKNOWN_VERSION, use.span(), "the language has " + feature.use() + ", which does not "
                    + "parse "
                    + feature.name() + " " + version.written() + ": a version parses a specification of its major,"
                    + " written for its minor or an earlier one");
        }
    }

    private FeatureUse featureUse(String expected, Set<String> names) {
        Token first = peek();
        Name feature = name(expected);
        VersionLiteral version = version("the version of " + Reporter.shown(feature.text()) + ", such as 1 or"
                + " 1.2");
        if (feature.text().equals(CoreFeature.NAME)) {
            report(SpecCodes.CORE_NAMED, first, "the core is not named on the uses line: every specification uses the "
                    + "core");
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

    public static Name nameOf(Token token) {
        return new Name(token.span(), token.text());
    }

    public Name name(String expected) {
        return nameOf(expect(Kind.WORD, expected));
    }

    /** A name that another system reads (of a header, a claim, a part): a word, or a string of plain text. */
    public Name stringOrName(String expected) {
        return is(Kind.STRING) ? stringName(advance()) : name(expected);
    }

    /**
     * A name written as a string: plain text, which holds no placeholder, is not empty and holds no control character.
     * Its text is the text of the string, each placeholder in it as written.
     */
    public Name stringName(Token token) {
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
            report(SyntaxCodes.PLACEHOLDER_IN_NAME, token, "a name written as a string is a plain string and cannot"
                    + " contain a ${name}: write a $ before { as \\$");
        } else if (!Tokens.isStringName(text.toString())) {
            report(SyntaxCodes.INVALID_NAME, token, text.isEmpty() ? "a name written as a string cannot be empty"
                    : "a name written as a string cannot contain a control character, not even as an escape");
        }
        return new Name(token.span(), text.toString(), token.text());
    }

    public IntegerLiteral number(String expected) {
        return (IntegerLiteral) expect(Kind.NUMBER, expected).value();
    }

    public StringLiteral string(String expected) {
        return calls((StringLiteral) expect(Kind.STRING, expected).value());
    }

    // the calls in the placeholders of a string are calls of a function provider, a feature of its own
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
    public Value value(String expected) {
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
    public CallArgument callArgument(String expected) {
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

    /**
     * Whether a word starts a statement somewhere, or is kept for later: a name alone in a query cannot be one.
     *
     * @param word the word
     * @return {@code true} when a name alone in a query cannot be it
     */
    public boolean notANameTerm(String word) {
        return allStarts.contains(word);
    }
}
