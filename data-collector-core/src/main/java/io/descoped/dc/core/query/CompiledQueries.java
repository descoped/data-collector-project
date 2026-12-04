package io.descoped.dc.core.query;

import io.descoped.dc.api.context.ExecutionContext;
import net.thisptr.jackson.jq.JsonQuery;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * The compiled queries of one run: every jq query and every regular expression of the plan, each compiled once by
 * {@link QueryCompiler} when the worker is built ({@link io.descoped.dc.core.compile.CompiledPlan}), and shared by the
 * threads of the run. A text is kept once for its language, whatever step it is in. The worker registers the table
 * in the services of the run's context, and the query handlers read it there ({@link #of(ExecutionContext)}). An
 * XPath expression is not kept: it is compiled each time it is evaluated.
 * <p>
 * A text the table does not hold is compiled when it is asked for and is not kept: every query of a step run without
 * a worker, and the split query of a {@code ForEach}, which is evaluated in a context without the run's services.
 */
public final class CompiledQueries {

    private static final CompiledQueries NONE = new CompiledQueries(Map.of(), Map.of());

    private final Map<String, JsonQuery> jq;
    private final Map<String, Pattern> regex;
    private final AtomicLong misses = new AtomicLong();

    private CompiledQueries(Map<String, JsonQuery> jq, Map<String, Pattern> regex) {
        this.jq = Map.copyOf(jq);
        this.regex = Map.copyOf(regex);
    }

    /**
     * The table of compiled queries.
     *
     * @param jq    the jq queries, by their text
     * @param regex the regular expressions, by their text
     * @return the table
     */
    public static CompiledQueries of(Map<String, JsonQuery> jq, Map<String, Pattern> regex) {
        return new CompiledQueries(jq, regex);
    }

    /**
     * The table of the run a context belongs to, from its services; for a context without one, a table that holds no
     * query, so that every query is compiled when it is asked for.
     *
     * @param context the context
     * @return the table
     */
    public static CompiledQueries of(ExecutionContext context) {
        CompiledQueries queries = context.services().get(CompiledQueries.class);
        return queries != null ? queries : NONE;
    }

    /**
     * A jq query: the table's, or else compiled now and not kept.
     *
     * @param text the query
     * @return the compiled query
     * @throws QuerySyntaxException if the query is compiled now and does not compile
     */
    public JsonQuery jq(String text) {
        JsonQuery query = text == null ? null : jq.get(text);
        if (query != null) {
            return query;
        }
        missed(text);
        return QueryCompiler.jq(text);
    }

    /**
     * A regular expression: the table's, or else compiled now and not kept.
     *
     * @param text the regular expression
     * @return the pattern
     * @throws QuerySyntaxException if the regular expression is compiled now and does not compile
     */
    public Pattern regex(String text) {
        Pattern pattern = text == null ? null : regex.get(text);
        if (pattern != null) {
            return pattern;
        }
        missed(text);
        return QueryCompiler.regex(text);
    }

    // a query the table does not hold is counted; null is no query
    private void missed(String text) {
        if (text != null) {
            misses.incrementAndGet();
        }
    }

    /**
     * How many times a jq query or a regular expression was asked for that the table does not hold, so that it was
     * compiled then, since the table was made. A test reads it to see that a run found every query it ran in its table.
     * The table of a context without one ({@link #of(ExecutionContext)}) is shared, and its count is of every such
     * context.
     *
     * @return the count
     */
    public long misses() {
        return misses.get();
    }

    /**
     * The jq queries the table holds.
     *
     * @return the texts
     */
    public Set<String> jqTexts() {
        return jq.keySet();
    }

    /**
     * The regular expressions the table holds.
     *
     * @return the texts
     */
    public Set<String> regexTexts() {
        return regex.keySet();
    }
}
