package io.descoped.dc.testkit.contract;

import io.descoped.dc.api.query.CompiledQuery;
import io.descoped.dc.api.query.QueryBinding;
import io.descoped.dc.api.query.QueryException;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.api.query.QuerySyntaxException;
import io.descoped.dc.testkit.log.CapturedLog;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * What every query language does, as tests: a provider's test class extends it, gives the language and a few queries
 * and documents of it, and passes. dc relies on it in this way:
 * <ul>
 *     <li><b>It says what it is.</b> Its name is a name the text can write, its version, meaning, what it gives, its
 *     title, the content type of its items and the {@code Accept} of a request whose answer it reads (a list of media
 *     ranges, which dc sends as a header) are given, the same each time they are asked, and what it says of
 *     itself ({@link QueryLanguage#splits()}, {@link QueryLanguage#takesBindings()}) is what its queries do. dc reads
 *     them once, to check a specification and to write the language's document for tools.</li>
 *     <li><b>A query is compiled once and run many times.</b> dc compiles each text of a specification once, when the
 *     specification is checked, and runs the compiled query on every document of every run: it gives the same for
 *     the same document, each time.</li>
 *     <li><b>No state between runs.</b> A compiled query run on one document and then another gives each document's
 *     own result, and a binding gives the value it is given on that run only.</li>
 *     <li><b>Safe on many threads.</b> The items of a run are worked on at once, so the same compiled query runs on
 *     several threads, each on its own document, and gives each thread its own document's result.</li>
 *     <li><b>A syntax error is a {@link QuerySyntaxException} with its place.</b> dc reports it at the query's place
 *     in the text, with the range the language gives, before any run: the range is where the problem is, within the
 *     text, or {@code null} when the language does not know where, as the provider's test says.</li>
 *     <li><b>A failure at run time is a {@link QueryException}.</b> A query that fails on a document, and bytes that
 *     are not a document of the language, fail with a {@code QueryException} (a query that splits nothing, asked to
 *     split, with an {@link UnsupportedOperationException}), and that failure shows nothing of the document, which is
 *     input from outside and may hold a secret: the contract reads its message and its causes' for the secret the
 *     document holds. dc then fails the step, as for any failure.</li>
 * </ul>
 * The documents the test gives hold a secret the contract makes: each test passes it to the document it asks for, and
 * a value query of the test gives it back. A language that cannot fail at run time, or that reads every sequence of
 * bytes, says so by giving no {@link #failing(String) failing query} or no {@link #notADocument(String) bytes that are
 * not a document}; the contract then holds that it does not fail.
 */
public abstract class QueryLanguageContract {

    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_-]*");
    private static final Pattern MEDIA_TYPE = Pattern.compile("[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-].*");
    // media ranges with their parameters, as an Accept header lists them (RFC 9110 12.5.1), on one line
    private static final Pattern MEDIA_RANGES = Pattern.compile("RANGE(?: *, *RANGE)*+".replace("RANGE",
            "[A-Za-z0-9!#$&^_.+*-]++/[A-Za-z0-9!#$&^_.+*-]++(?: *; *[A-Za-z0-9_.+-]++=[A-Za-z0-9_.+-]++)*+"));
    private static final Set<String> TERMS = Set.of("body", "json-items", "xml-items");
    private static final int THREADS = 8;
    private static final int RUNS = 50;

    /**
     * Creates the contract's tests.
     */
    protected QueryLanguageContract() {
        // the subclass gives the language and its samples
    }

    /**
     * A query of the language and what it gives.
     *
     * @param query the text of the query, as a specification writes it
     * @param gives what it gives for the document of a secret, as a function of the secret
     */
    public record Sample(String query, Function<String, Object> gives) {
    }

    /**
     * A text that is not a query of the language, and where the language says its problem is.
     *
     * @param text  the text
     * @param range the place of its problem, or {@code null} when the language does not say where
     */
    public record SyntaxError(String text, QuerySyntaxException.Range range) {
    }

    /**
     * A query and a document it fails on when it runs.
     *
     * @param query    the text of the query, which compiles
     * @param document the bytes of the document
     */
    public record Failing(String query, byte[] document) {

        /**
         * A failing query and its document, neither null.
         *
         * @param query    the text of the query
         * @param document the bytes of the document
         */
        public Failing {
            Objects.requireNonNull(query, "query");
            Objects.requireNonNull(document, "document");
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Failing that && query.equals(that.query) && Arrays.equals(document, that.document);
        }

        @Override
        public int hashCode() {
            return 31 * query.hashCode() + Arrays.hashCode(document);
        }

        @Override
        public String toString() {
            // the document's size only: a contract's document may hold its secret
            return "Failing[query=" + query + ", document=" + document.length + " bytes]";
        }
    }

    /**
     * A query that reads a binding, and what it gives for two values of it.
     *
     * @param query       the text of the query
     * @param name        the name it reads, {@code $name}
     * @param first       a value of the binding
     * @param firstGives  what the query gives on the document for the first value
     * @param second      another value
     * @param secondGives what it gives for the second
     */
    public record Bound(String query, String name, Object first, Object firstGives, Object second,
                        Object secondGives) {
    }

    /**
     * The language.
     *
     * @return a new instance of the provider, as the service loader makes it
     */
    protected abstract QueryLanguage language();

    /**
     * A document of the language, as the bytes a source answers with, that holds a secret where {@link #value()}
     * finds it. For a language that reads its input, the text of the input.
     *
     * @param secret the secret
     * @return the bytes
     */
    protected abstract byte[] document(String secret);

    /**
     * A query that gives one value of the {@link #document(String) document}.
     *
     * @return the query and what it gives
     */
    protected abstract Sample value();

    /**
     * A query that splits the {@link #document(String) document} into items, and their number.
     *
     * @return the query and the number of items it gives (an {@code Integer}, whatever the secret), or empty for a
     * language whose queries split nothing
     */
    protected abstract Optional<Sample> split();

    /**
     * A text that is not a query of the language.
     *
     * @return the text and where its problem is
     */
    protected abstract SyntaxError syntaxError();

    /**
     * A query and a document, holding a secret, that it fails on when it runs.
     *
     * @param secret the secret
     * @return the query and the document, or empty when no query of the language fails on a document it reads
     */
    protected Optional<Failing> failing(String secret) {
        return Optional.empty();
    }

    /**
     * A document of the language cut off inside a string or a text that holds a secret, so that it is not a document
     * of the language. The contract tries a bare word that holds the secret as well.
     *
     * @param secret the secret
     * @return the bytes, or empty when the language reads every sequence of bytes as a document
     */
    protected Optional<byte[]> notADocument(String secret) {
        return Optional.empty();
    }

    /**
     * The loggers the language logs under, which the contract reads, at every level, for the secret of a document.
     *
     * @return the names of the loggers; the package of the language by default
     */
    protected List<String> loggers() {
        return List.of(language().getClass().getPackageName());
    }

    /**
     * A query that reads a binding, run on the {@link #document(String) document}.
     *
     * @return the query, or empty for a language that takes no bindings
     */
    protected Optional<Bound> bound() {
        return Optional.empty();
    }

    // the document as the engine gives it to a query: the text of the input, or the document read from its bytes
    private static Object read(QueryLanguage language, byte[] bytes) {
        return language.readsInput() ? new String(bytes, StandardCharsets.UTF_8) : language.parse(bytes);
    }

    private Object value(QueryLanguage language, CompiledQuery query, String secret) {
        return query.value(read(language, document(secret)), List.of());
    }

    private static List<String> serialized(QueryLanguage language, List<?> items) {
        return items.stream().map(item -> new String(language.serialize(item), StandardCharsets.UTF_8)).toList();
    }

    /**
     * The language's name is a name of the text, and what it says of itself is given, the same each time, and holds
     * for its queries.
     */
    @Test
    public void thatTheLanguageSaysWhatItIs() {
        QueryLanguage language = language();
        String name = language.name();
        assertNotNull(name, "a name");
        assertTrue(NAME.matcher(name).matches(), () -> "the name is valid in a specification: " + name);
        assertFalse(TERMS.contains(name), () -> "the name is a term of a query: " + name);
        assertEquals(name, language.name(), "the name is the same each time");
        assertNotNull(language.version(), "a version");
        assertEquals(language.version(), language.version(), "the version is the same each time");
        assertFalse(blank(language.meaning()), "a meaning");
        assertFalse(blank(language.gives()), "what it returns");
        assertFalse(blank(language.title()), "a title");
        assertTrue(language.contentType() != null && MEDIA_TYPE.matcher(language.contentType()).matches(),
                () -> "the content type of its items is a media type: " + language.contentType());
        assertTrue(language.accept() != null && MEDIA_RANGES.matcher(language.accept()).matches(),
                () -> "its Accept is a list of media ranges: " + language.accept());
        assertEquals(language.accept(), language.accept(), "the Accept is the same each time");
        assertEquals(split().isPresent(), language.splits(), "a language that splits returns a query that splits");
        assertEquals(bound().isPresent(), language.takesBindings(),
                "a language that takes bindings returns a query that reads one");
        split().ifPresent(split -> assertTrue(language.compile(split.query()).splits(),
                "the query that splits reports that it splits"));
        if (!language.splits()) {
            assertFalse(language.compile(value().query()).splits(), "no query of a language that splits nothing splits");
        }
    }

    /**
     * A query compiled once gives the same for the same document each time it runs, on a document read again or on
     * the same one; the items of a split are items of the language, which it writes as bytes.
     */
    @Test
    public void thatAQueryIsCompiledOnceAndRunMany() {
        QueryLanguage language = language();
        String secret = Leaks.secret();
        Sample value = value();
        CompiledQuery query = language.compile(value.query());
        Object expected = value.gives().apply(secret);
        Object document = read(language, document(secret));
        for (int run = 0; run < 3; run++) {
            assertEquals(expected, value(language, query, secret), "run " + run + " on the document read again");
            assertEquals(expected, query.value(document, List.of()), "run " + run + " on the same document");
        }
        Optional<Sample> split = split();
        if (split.isPresent()) {
            CompiledQuery splitting = language.compile(split.get().query());
            List<?> items = splitting.split(read(language, document(secret)), List.of());
            assertEquals(split.get().gives().apply(secret), items.size(), "the number of items");
            for (Object item : items) {
                assertTrue(language.isItem(item), "an item of a split is an item of the language");
                assertTrue(language.serialize(item).length > 0, "an item is written as bytes");
            }
            assertEquals(serialized(language, items), serialized(language,
                    splitting.split(read(language, document(secret)), List.of())), "a second split returns the same "
                            + "items");
        }
    }

    /**
     * A compiled query run on one document and then another gives each its own result, and a binding gives the value
     * of its run only.
     */
    @Test
    public void thatNoStateIsKeptBetweenRuns() {
        QueryLanguage language = language();
        Sample value = value();
        CompiledQuery query = language.compile(value.query());
        String first = Leaks.secret();
        String second = Leaks.secret();
        assertEquals(value.gives().apply(first), value(language, query, first));
        assertEquals(value.gives().apply(second), value(language, query, second));
        assertEquals(value.gives().apply(first), value(language, query, first), "the first document again");

        Optional<Bound> bound = bound();
        if (bound.isPresent()) {
            Bound binding = bound.get();
            CompiledQuery reads = language.compile(binding.query());
            Object document = read(language, document(first));
            List<QueryBinding> one = List.of(new QueryBinding(binding.name(), "first", binding.first()));
            List<QueryBinding> two = List.of(new QueryBinding(binding.name(), "second", binding.second()));
            assertEquals(binding.firstGives(), reads.value(document, one), "the first value");
            assertEquals(binding.secondGives(), reads.value(document, two), "the second value");
            assertEquals(binding.firstGives(), reads.value(document, one), "the first value again");
        }
    }

    /**
     * The same compiled query, run at once on many threads, each on a document of its own, gives each thread its own
     * document's result.
     *
     * @throws Exception if a thread cannot be waited for
     */
    @Test
    public void thatAQueryIsSafeOnManyThreads() throws Exception {
        QueryLanguage language = language();
        Sample value = value();
        CompiledQuery query = language.compile(value.query());
        Optional<Sample> split = split();
        CompiledQuery splitting = split.map(sample -> language.compile(sample.query())).orElse(null);
        Concurrently.run(THREADS, _ -> {
            String secret = Leaks.secret();
            for (int run = 0; run < RUNS; run++) {
                assertEquals(value.gives().apply(secret), value(language, query, secret));
                if (splitting != null) {
                    assertEquals(split.get().gives().apply(secret), splitting.split(read(language,
                            document(secret)), List.of()).size());
                }
            }
        });
    }

    /**
     * A text that is not a query fails to compile with a {@link QuerySyntaxException} that says what is wrong, and
     * where, as the language knows it.
     */
    @Test
    public void thatASyntaxErrorIsAQuerySyntaxExceptionWithItsPlace() {
        SyntaxError error = syntaxError();
        QueryLanguage language = language();
        String text = error.text();
        QuerySyntaxException thrown = assertThrows(QuerySyntaxException.class, () -> language.compile(text));
        assertFalse(blank(thrown.problem()), "the problem is reported");
        assertEquals(error.range(), thrown.range(), "the location of the problem");
        if (thrown.range() != null) {
            QuerySyntaxException.Range range = thrown.range();
            assertTrue(range.start() >= 0 && range.start() <= range.end() && range.end() <= error.text().length(),
                    () -> "the location is within the query: " + range);
        }
    }

    /**
     * A query that fails on a document, and bytes that are not a document, fail with a {@link QueryException} that
     * shows nothing of the document, in its message, its causes' or a line the language logs at any level; a language
     * that cannot fail so reads what it is given. A query that splits nothing, asked to split, fails with an
     * {@link UnsupportedOperationException}.
     */
    @Test
    public void thatAFailureAtRunTimeIsAQueryException() {
        QueryLanguage language = language();
        String secret = Leaks.secret();
        // a word of letters and digits alone, which a parser shows as the token it did not expect
        String word = "abc" + secret.replace("-", "");
        List<String> secrets = List.of(secret, secret.replace("-", ""));
        try (CapturedLog log = CapturedLog.open(loggers().toArray(String[]::new))) {
            Optional<Failing> failing = failing(secret);
            if (failing.isPresent()) {
                CompiledQuery query = language.compile(failing.get().query());
                QueryException thrown = assertThrows(QueryException.class,
                        () -> query.value(read(language, failing.get().document()), List.of()),
                        "a query that fails at run time");
                Leaks.assertNotShown(thrown, secrets, "the failure of a query");
            } else {
                assertDoesNotFail(language, value().query(), document(secret));
            }
            Optional<byte[]> notADocument = notADocument(secret);
            if (notADocument.isPresent()) {
                byte[] notOne = notADocument.get();
                QueryException thrown = assertThrows(QueryException.class, () -> language.parse(notOne),
                        "bytes that are not a document");
                Leaks.assertNotShown(thrown, secrets, "the failure to read a document");
            } else {
                byte[] bytes = ("\u0000ÿ " + secret + " <{[\"").getBytes(StandardCharsets.UTF_8);
                assertDoesNotFail(language, value().query(), bytes);
            }
            try {
                language.parse(utf8(word));
            } catch (QueryException e) {
                Leaks.assertNotShown(e, secrets, "the failure to read a bare word");
            } catch (RuntimeException e) {
                fail("bytes that are not a document fail with a QueryException, not " + e.getClass().getName(), e);
            }
            Leaks.assertNotLogged(log, secrets);
        }
        for (String text : split().map(sample -> List.of(value().query(), sample.query()))
                .orElse(List.of(value().query()))) {
            CompiledQuery query = language.compile(text);
            if (!query.splits()) {
                Object document = read(language, document(secret));
                assertThrows(UnsupportedOperationException.class, () -> query.split(document, List.of()),
                        "a query that splits nothing, asked to split");
            }
        }
    }

    private static void assertDoesNotFail(QueryLanguage language, String text, byte[] bytes) {
        try {
            Object document = read(language, bytes);
            language.compile(text).value(document, List.of());
        } catch (RuntimeException e) {
            fail("a language that declares it does not fail failed with " + e.getClass().getName(), e);
        }
    }

    private static boolean blank(String text) {
        return text == null || text.isBlank();
    }

    /**
     * The bytes of a text in UTF-8, for the documents of a test.
     *
     * @param text the text
     * @return the bytes
     */
    protected static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
