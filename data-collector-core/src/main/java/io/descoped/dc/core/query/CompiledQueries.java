package io.descoped.dc.core.query;

import io.descoped.dc.api.handler.QueryException;
import io.descoped.dc.api.query.CompiledQuery;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.api.query.QuerySyntaxException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The compiled queries of one run: every query of the model that the run evaluates, each compiled once by its language
 * when the worker is built ({@link io.descoped.dc.core.compile.CompiledModel}), and shared by the threads of the run,
 * and the languages that compiled them. A text is kept once for its language, whatever step it is in.
 * <p>
 * A text the table does not hold is compiled when it is asked for and is not kept, and counted ({@link #misses()}).
 */
public final class CompiledQueries {

    private final QueryLanguages languages;
    private final Map<String, Map<String, CompiledQuery>> queries;
    private final AtomicLong misses = new AtomicLong();

    private CompiledQueries(QueryLanguages languages, Map<String, Map<String, CompiledQuery>> queries) {
        this.languages = languages;
        Map<String, Map<String, CompiledQuery>> copy = new LinkedHashMap<>();
        queries.forEach((language, texts) -> copy.put(language, Map.copyOf(texts)));
        this.queries = Map.copyOf(copy);
    }

    /**
     * The table of compiled queries.
     *
     * @param languages the languages
     * @param queries   the compiled queries, by the name of their language and their text
     * @return the table
     */
    public static CompiledQueries of(QueryLanguages languages, Map<String, Map<String, CompiledQuery>> queries) {
        return new CompiledQueries(Objects.requireNonNull(languages, "languages"), queries);
    }

    /**
     * The language of a name.
     *
     * @param name the name
     * @return the language
     * @throws QueryException if no provider has the name
     */
    public QueryLanguage language(String name) {
        QueryLanguage language = languages.find(name);
        if (language == null) {
            throw new QueryException("No query language " + name);
        }
        return language;
    }

    /**
     * A query: the table's, or else compiled now and not kept.
     *
     * @param language the name of its language
     * @param text     its text
     * @return the compiled query
     * @throws QueryException if no provider has the language, or the query is compiled now and does not compile
     */
    public CompiledQuery query(String language, String text) {
        CompiledQuery query = queries.getOrDefault(language, Map.of()).get(text);
        if (query != null) {
            return query;
        }
        QueryLanguage provider = language(language);
        misses.incrementAndGet();
        return compile(provider, text);
    }

    /**
     * Compiles a query.
     *
     * @param language its language
     * @param text     its text
     * @return the compiled query
     * @throws QuerySyntaxException if the text does not compile, with the message that names the language and shows
     *                              the text
     */
    static CompiledQuery compile(QueryLanguage language, String text) {
        try {
            return Objects.requireNonNull(language.compile(text), "compiled query");
        } catch (QuerySyntaxException e) {
            throw new QuerySyntaxException(describe(language, text, e), e.range(), e);
        }
    }

    /**
     * What a query that does not compile is reported as: the language's title, the query's text, which is the
     * specification's, and the problem the language gave.
     *
     * @param language the language
     * @param text     the query's text
     * @param failure  what the language threw
     * @return the message
     */
    static String describe(QueryLanguage language, String text, QuerySyntaxException failure) {
        return "The " + language.title() + " \"" + text + "\" does not compile: " + failure.problem();
    }

    /**
     * How many times a query was asked for that the table does not hold, so that it was compiled then, since the table
     * was made. A test reads it to see that a run found every query it ran in its table.
     *
     * @return the count
     */
    public long misses() {
        return misses.get();
    }

    /**
     * The texts the table holds of a language.
     *
     * @param language the name of the language
     * @return the texts
     */
    public Set<String> texts(String language) {
        return queries.getOrDefault(language, Map.of()).keySet();
    }
}
