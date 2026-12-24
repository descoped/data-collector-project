package io.descoped.dc.core.engine;

import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.api.ResponseBody;
import io.descoped.dc.api.model.api.StreamFormat;
import io.descoped.dc.api.model.api.StreamItems;
import io.descoped.dc.api.query.QueryException;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.core.document.DocumentKind;
import io.descoped.dc.core.document.DocumentParserFeature;
import io.descoped.dc.core.document.JsonTokenParser;
import io.descoped.dc.core.document.XmlTokenParser;
import io.descoped.dc.core.query.CompiledQueries;
import io.descoped.dc.core.query.QueryBindings;
import io.descoped.dc.core.query.QueryCodes;
import io.descoped.dc.core.value.ValueText;
import io.descoped.dc.core.value.Values;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Evaluates the queries of the model on a document, as a value, as text or as a list of items. A query in a language
 * is evaluated by its language ({@link QueryLanguage}), from the run's table of compiled queries: a language that reads
 * its input gets the text of the query before it, any other the document, as one of its own items when it is one and
 * else read from the document's bytes. A value keeps the type its language gives it; {@code body} gives text, a name
 * its value with its type, and a whole number or a boolean itself. As text a value is written as {@link ValueText}
 * writes it. A query never reads a binary document ({@code query.binary-document}), nor does {@code body}. A failure never shows
 * the document or the text of a query, which may hold a secret, except where a failure names the query's text.
 */
public final class QueryRunner {

    private static final String NOT_A_LIST = "queryList is not supported!";

    private final CompiledQueries queries;

    public QueryRunner(CompiledQueries queries) {
        this.queries = queries;
    }

    /**
     * The run's table of compiled queries.
     *
     * @return the table
     */
    public CompiledQueries compiled() {
        return queries;
    }

    /**
     * The result of a query as a value, with its type.
     *
     * @param query     the query
     * @param document  the document it reads
     * @param response  the body of the response in scope, which {@code body} reads
     * @param variables the variables, which bindings and names read
     * @return the value, or {@code null}
     */
    public Object value(Query query, Doc document, Doc response, Map<String, Object> variables) {
        return switch (query) {
            case LanguageQuery language -> language(language, document, response, variables);
            case ResponseBody _ -> new String(readable(response).bytes(), StandardCharsets.UTF_8);
            case StreamItems _ -> throw new QueryException("An item stream returns no value");
            case Reference reference -> reference(reference, variables);
            case Literal(var value) -> value;
        };
    }

    /**
     * The value of a {@code next}: its query's value, with its whole number added ({@link Values#add}).
     *
     * @param next      the next
     * @param whose     whose next it is, for the message of a failure: "the feed 'events'"
     * @param document  the document it reads
     * @param response  the body of the response in scope
     * @param variables the variables
     * @return the value, or {@code null}
     * @throws QueryException when a whole number is added to a value that is not one; the message never shows the
     *                        value
     */
    public Object next(Next next, String whose, Doc document, Doc response, Map<String, Object> variables) {
        Object value = value(next.query(), document, response, variables);
        try {
            return Values.add(value, next.add());
        } catch (IllegalArgumentException e) {
            throw new QueryException("The next " + next.name() + " of " + whose + " adds " + next.add() + ": "
                    + e.getMessage());
        }
    }

    /**
     * The result of a query as text: its value written as {@link ValueText} writes it.
     *
     * @param query     the query
     * @param document  the document it reads
     * @param response  the body of the response in scope, which {@code body} reads
     * @param variables the variables, which bindings and names read
     * @return the text, or {@code null}
     */
    public String text(Query query, Doc document, Doc response, Map<String, Object> variables) {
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
    public List<Doc> items(Query split, Doc document, Map<String, Object> variables) {
        if (!(split instanceof LanguageQuery query)) {
            throw new UnsupportedOperationException(NOT_A_LIST);
        }
        QueryLanguage language = queries.language(query.language());
        Object read = read(language, readable(document));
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
    public static DocumentParserFeature stream(StreamItems items) {
        return items.format() == StreamFormat.JSON ? new JsonTokenParser() : new XmlTokenParser();
    }

    // a query in a language: on the text of its input, or on the document
    private Object language(LanguageQuery query, Doc document, Doc response, Map<String, Object> variables) {
        QueryLanguage language = queries.language(query.language());
        Object read = language.readsInput() ? text(query.input(), document, response, variables)
                : read(language, readable(document));
        return queries.query(query.language(), query.text())
                .value(read, QueryBindings.of(language, query.bindings(), variables));
    }

    // a document a query may read: any but a binary body that holds something
    private static Doc readable(Doc document) {
        DocumentKind kind = document.kind();
        if (kind != null && kind.isBinary() && document.bytes().length > 0) {
            throw binary(kind);
        }
        return document;
    }

    // the failure of a query of a binary document: its kind, never its content
    public static QueryException binary(DocumentKind kind) {
        return new QueryException(QueryCodes.BINARY_DOCUMENT + ": A query does not read a binary document, and this"
                + " one is " + kind.label() + ": store keeps it as it is");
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
}
