package io.descoped.dc.core.engine;

import io.descoped.dc.api.handler.DocumentParserFeature;
import io.descoped.dc.api.handler.QueryException;
import io.descoped.dc.api.model.Eval;
import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.ResponseBody;
import io.descoped.dc.api.model.StreamFormat;
import io.descoped.dc.api.model.StreamItems;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.core.document.JsonTokenParser;
import io.descoped.dc.core.document.XmlTokenParser;
import io.descoped.dc.core.el.ValueText;
import io.descoped.dc.core.query.CompiledQueries;
import io.descoped.dc.core.query.QueryBindings;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Evaluates the queries of the model on a document, as a value, as text or as a list of items. A query in a language
 * is evaluated by its language ({@link QueryLanguage}), from the run's table of compiled queries: a language that reads
 * its input gets the text of the query before it, any other the document, as one of its own items when it is one and
 * else read from the document's bytes. A value keeps the type its language gives it; {@code body} gives text, and an
 * expression its value with its type. As text a value is written as {@link ValueText} writes it. A failure never shows
 * the document or the text of a query, which may hold a secret, except where a failure names the query's text.
 */
final class QueryRunner {

    private static final String NOT_A_LIST = "queryList is not supported!";

    private final CompiledQueries queries;
    private final Expressions expressions;

    QueryRunner(CompiledQueries queries, Expressions expressions) {
        this.queries = queries;
        this.expressions = expressions;
    }

    /**
     * The result of a query as a value, with its type.
     *
     * @param query     the query
     * @param document  the document it reads
     * @param response  the body of the response in scope, which {@code body} reads
     * @param variables the variables, which bindings and expressions read
     * @return the value, or {@code null}
     */
    Object value(Query query, Doc document, byte[] response, Map<String, Object> variables) {
        return switch (query) {
            case LanguageQuery language -> language(language, document, response, variables);
            case Eval eval -> eval(eval, document, response, variables);
            case ResponseBody _ -> new String(response, StandardCharsets.UTF_8);
            case StreamItems _ -> throw new QueryException("An item stream gives no value");
            case Reference reference -> reference(reference, variables);
        };
    }

    /**
     * The result of a query as text: its value written as {@link ValueText} writes it.
     *
     * @param query     the query
     * @param document  the document it reads
     * @param response  the body of the response in scope, which {@code body} reads
     * @param variables the variables, which bindings and expressions read
     * @return the text, or {@code null}
     */
    String text(Query query, Doc document, byte[] response, Map<String, Object> variables) {
        return ValueText.of(value(query, document, response, variables));
    }

    /**
     * The items a query splits a document into, in order, each written by its language when its bytes are needed.
     *
     * @param split     the query
     * @param document  the document
     * @param variables the variables, which bindings read
     * @return the items
     */
    List<Doc> items(Query split, Doc document, Map<String, Object> variables) {
        if (!(split instanceof LanguageQuery query)) {
            throw new UnsupportedOperationException(NOT_A_LIST);
        }
        QueryLanguage language = queries.language(query.language());
        Object read = read(language, document);
        List<?> parts = queries.query(query.language(), query.text())
                .split(read, QueryBindings.of(language, query.bindings(), variables));
        return parts.stream().map(part -> Doc.item(part, language::serialize)).toList();
    }

    /**
     * The parser of an item stream, which reads its items from the file of the response one at a time and writes
     * each.
     *
     * @param items the item stream
     * @return the parser
     */
    static DocumentParserFeature stream(StreamItems items) {
        return items.format() == StreamFormat.JSON ? new JsonTokenParser() : new XmlTokenParser();
    }

    // a query in a language: on the text of its input, or on the document
    private Object language(LanguageQuery query, Doc document, byte[] response, Map<String, Object> variables) {
        QueryLanguage language = queries.language(query.language());
        Object read = language.readsInput() ? text(query.input(), document, response, variables)
                : read(language, document);
        return queries.query(query.language(), query.text())
                .value(read, QueryBindings.of(language, query.bindings(), variables));
    }

    // the document as the language reads it: one of its own items as it is, any other from its bytes
    private static Object read(QueryLanguage language, Doc document) {
        Object node = document.node();
        return node != null && language.isItem(node) ? node : language.parse(document.bytes());
    }

    // the value of a name, with its type; a name the step does not see fails, which only a run after a process step
    // can meet
    private static Object reference(Reference reference, Map<String, Object> variables) {
        if (!variables.containsKey(reference.name())) {
            throw new QueryException("The value " + reference.name() + " is not set");
        }
        return variables.get(reference.name());
    }

    // the expression's value, with its type, in the scope of the variables and, with an input, the input's value
    // under its name
    private Object eval(Eval eval, Doc document, byte[] response, Map<String, Object> variables) {
        Map<String, Object> scope = variables;
        if (eval.input() != null) {
            scope = new LinkedHashMap<>(variables);
            scope.put(eval.bind(), value(eval.input(), document, response, variables));
        }
        return expressions.expression(Expressions.text(eval.expression())).value(expressions.scope(scope));
    }
}
