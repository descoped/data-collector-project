package io.descoped.dc.core.compile;

import io.descoped.dc.api.model.Eval;
import io.descoped.dc.api.model.Expression;
import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.ResponseBody;
import io.descoped.dc.api.model.StreamItems;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.core.el.CompiledExpression;
import io.descoped.dc.core.el.CompiledTemplate;
import io.descoped.dc.core.el.CompiledTexts;
import io.descoped.dc.core.el.ExpressionCompiler;
import io.descoped.dc.core.el.ExpressionSyntaxException;
import io.descoped.dc.api.query.CompiledQuery;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.api.query.QuerySyntaxException;
import io.descoped.dc.core.query.CompiledQueries;
import io.descoped.dc.core.query.QueryCodes;
import io.descoped.dc.core.query.QueryLanguages;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * The texts and queries of a model as they are compiled, and the diagnostics of those that do not compile. A text is
 * kept once for each way it is compiled, as a template or as an expression, and a query once for its language. A
 * text that does not compile is an error at its place: its code and message are those of
 * {@link ExpressionCompiler}, or {@link QueryCodes#SYNTAX} with the problem the query's language gives, and its range
 * the offsets in the text. The same problem at the same place is reported once.
 */
final class TextTable {

    private static final String BINDINGS = "bindings";
    private static final String SPLIT = "split";
    // the field of a language query that holds its text
    private static final String QUERY_TEXT = "text";

    private final QueryLanguages languages;
    private final Map<String, CompiledTemplate> templates = new LinkedHashMap<>();
    private final Map<String, CompiledExpression> expressions = new LinkedHashMap<>();
    private final Map<String, Map<String, CompiledQuery>> queries = new LinkedHashMap<>();
    private final List<Diagnostic> diagnostics = new ArrayList<>();
    private final Set<Place> reported = new HashSet<>();

    /**
     * An empty table, for the queries of the given languages.
     *
     * @param languages the languages
     */
    TextTable(QueryLanguages languages) {
        this.languages = languages;
    }

    /**
     * A value as the engine asks for its text: a template as written, an expression between <code>${</code> and
     * <code>}</code>, a literal as its text.
     *
     * @param value the value, or {@code null}
     * @return the text, or {@code null}
     */
    static String text(Value value) {
        return switch (value) {
            case null -> null;
            case Template template -> template.text();
            case Expression expression -> "${" + expression.text() + "}";
            case Literal literal -> literal.text();
        };
    }

    /**
     * Compiles a text as a template.
     *
     * @param at    the address of what holds the text, or {@code null} for the specification
     * @param field the field, or {@code null}
     * @param text  the text, or {@code null} for none
     */
    void template(StepAddress at, String field, String text) {
        compile(at, field, text, templates, ExpressionCompiler::template);
    }

    /**
     * Compiles a text as one expression, which may be text without one.
     *
     * @param at    the address of what holds the text, or {@code null} for the specification
     * @param field the field, or {@code null}
     * @param text  the text, or {@code null} for none
     */
    void expression(StepAddress at, String field, String text) {
        compile(at, field, text, expressions, ExpressionCompiler::expression);
    }

    /**
     * Compiles a text as one expression that is JEXL also when it holds no <code>${</code>.
     *
     * @param at    the address of what holds the text
     * @param field the field
     * @param text  the text, or {@code null} for none
     */
    void value(StepAddress at, String field, String text) {
        compile(at, field, text, expressions, ExpressionCompiler::value);
    }

    // a text is compiled at every place, since a field may refuse what another accepts, and kept once. An expression
    // and a value share one table: for a text both accept they compile to the same expression, so the first kept
    // serves both
    private <T> void compile(StepAddress at, String field, String text, Map<String, T> table,
                             Function<String, T> compiler) {
        if (text == null) {
            return;
        }
        try {
            table.putIfAbsent(text, compiler.apply(text));
        } catch (ExpressionSyntaxException e) {
            report(at, field, e.code(), new Diagnostic.Range(e.start(), e.end()), e.describe(text));
        }
    }

    /**
     * The language of a name, which the limits of dc have found among the providers.
     *
     * @param name the name
     * @return the language
     */
    QueryLanguage language(String name) {
        return Objects.requireNonNull(languages.find(name), "a checked model within the limits names a language dc has");
    }

    /**
     * Compiles a query, once for its language and its text. A text that does not compile is not kept, so it is
     * reported at each place it is in.
     *
     * @param at       the address of the query
     * @param language its language
     * @param text     its text
     */
    void query(StepAddress at, QueryLanguage language, String text) {
        Map<String, CompiledQuery> texts = queries.computeIfAbsent(language.name(), name -> new LinkedHashMap<>());
        if (text == null || texts.containsKey(text)) {
            return;
        }
        try {
            texts.put(text, Objects.requireNonNull(language.compile(text), "compiled query"));
        } catch (QuerySyntaxException e) {
            report(at, QUERY_TEXT, QueryCodes.SYNTAX, e.range(), "The " + language.title() + " \"" + text
                    + "\" does not compile: " + e.problem());
        } catch (RuntimeException e) {
            // a provider that fails otherwise: its message is not shown, since it may hold anything, so the class of
            // the failure alone says what went wrong
            report(at, QUERY_TEXT, QueryCodes.SYNTAX, null, "The " + language.title() + " \"" + text
                    + "\" does not compile: the language failed with " + e.getClass().getName());
        }
    }

    /**
     * Checks that the split of an {@code items} or an {@code each} step splits: a query of a language whose compiled
     * query {@linkplain CompiledQuery#splits() splits}, or an item stream. A query that gives one value, the response
     * body and an expression are an error at the step's field {@code split}; a query that did not compile is already
     * one.
     *
     * @param at    the address of the step
     * @param split its split
     */
    void split(StepAddress at, Query split) {
        String what = switch (split) {
            case LanguageQuery query -> {
                CompiledQuery compiled = queries.getOrDefault(query.language(), Map.of()).get(query.text());
                yield compiled == null || compiled.splits() ? null
                        : "The " + language(query.language()).title() + " \"" + query.text() + "\" gives one value";
            }
            case StreamItems ignored -> null;
            case ResponseBody ignored -> "The response body is one value";
            case Eval ignored -> "An expression gives one value";
            case Reference ignored -> "A name gives one value";
        };
        if (what != null) {
            report(at, SPLIT, QueryCodes.NOT_A_SPLIT, null, what + " and splits nothing: the split of items or"
                    + " each is a query that gives a list, such as jq '.items[]', xpath '/feed/entry' or css 'li'");
        }
    }

    /**
     * Whether the text of a query of a language that reads the document holds no <code>${</code>; one that does is an
     * error, and is not compiled.
     *
     * @param at       the address of the query
     * @param language its language
     * @param text     the text
     * @return {@code true} when it holds none
     */
    boolean isNotTemplate(StepAddress at, QueryLanguage language, String text) {
        Diagnostic.Range range = QueryCodes.templateRange(text);
        if (range != null) {
            String how = language.takesBindings()
                    ? "a value of the run is given to a query with a binding, which the query reads as $name"
                    : "a " + language.title() + " takes no value of the run";
            report(at, QUERY_TEXT, QueryCodes.TEMPLATE, range, "A query text is not a template: the ${ at offset "
                    + range.start() + " is not evaluated; " + how);
        }
        return range == null;
    }

    /**
     * Checks the bindings of a query whose language takes them: each name is one a query reads as {@code $name}, and
     * a query that is evaluated without the run's variables has none.
     *
     * @param at               the address of the query
     * @param bindings         the bindings
     * @param withoutVariables whether the query is evaluated without the run's variables
     */
    void bindings(StepAddress at, Map<String, String> bindings, boolean withoutVariables) {
        List<String> unreadable = bindings.keySet().stream().filter(name -> !QueryCodes.isBindingName(name))
                .toList();
        if (!unreadable.isEmpty()) {
            report(at, BINDINGS, QueryCodes.BINDING_NAME, null, "A query reads a binding as $name, so its name"
                    + " is a letter or an underscore, then letters, digits and underscores: " + unreadable);
        }
        if (withoutVariables && !bindings.isEmpty()) {
            report(at, BINDINGS, QueryCodes.BINDING_OUT_OF_SCOPE, null, "The query is the split query of a"
                    + " ForEach, or under it, which is evaluated without the run's variables: its bindings "
                    + bindings.keySet().stream().map(name -> "$" + name).toList() + " can have no value");
        }
    }

    private void report(StepAddress at, String field, String code, Diagnostic.Range range, String message) {
        if (reported.add(new Place(at, field, code, range))) {
            diagnostics.add(new Diagnostic(Diagnostic.Severity.ERROR, code, at, field, range, message, null));
        }
    }

    /**
     * A text as it was compiled as a template.
     *
     * @param text the text
     * @return the template, or {@code null} when the text was not compiled as one
     */
    CompiledTemplate compiledTemplate(String text) {
        return text == null ? null : templates.get(text);
    }

    /**
     * A text as it was compiled as an expression.
     *
     * @param text the text
     * @return the expression, or {@code null} when the text was not compiled as one
     */
    CompiledExpression compiledExpression(String text) {
        return text == null ? null : expressions.get(text);
    }

    /**
     * The compiled texts.
     *
     * @return the table
     */
    CompiledTexts texts() {
        return CompiledTexts.of(templates, expressions);
    }

    /**
     * The compiled queries.
     *
     * @return the table
     */
    CompiledQueries queries() {
        return CompiledQueries.of(languages, queries);
    }

    /**
     * The diagnostics, in the order they were found.
     *
     * @return the diagnostics
     */
    List<Diagnostic> diagnostics() {
        return List.copyOf(diagnostics);
    }

    // where a problem is: the address and field of what holds the text, the code and the offsets
    private record Place(StepAddress at, String field, String code, Diagnostic.Range range) {
    }
}
