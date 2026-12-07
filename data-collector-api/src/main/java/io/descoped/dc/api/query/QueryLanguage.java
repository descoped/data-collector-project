package io.descoped.dc.api.query;

import io.descoped.dc.api.model.FeatureVersion;

/**
 * A query language of specifications, found by its name: a query is written as the language's name and its text, such
 * as <code>jq '.id'</code> or <code>css 'a.next::attr(href)'</code>, and the name is looked up among the providers of
 * this interface only; a specification never names a class. dc has {@code jq}, {@code xpath} and {@code regex} in
 * data-collector-core and {@code css} in data-collector-query-css.
 *
 * <p>A query language is a feature of the language of its own: a specification names it, with the version it is
 * written for, on its {@code uses} line ({@code uses api 1, jq 1}), and dc refuses one that names a version the
 * provider does not read ({@link #version()}). The provider says what a query of it is and what it gives
 * ({@link #meaning()}, {@link #gives()}).
 *
 * <p>A provider is a service: it is registered with {@code provides} in its {@code module-info.java} and in
 * {@code META-INF/services}, and it has a public constructor without parameters. Providers are loaded once, and one
 * provider serves every run, so it and the queries it compiles are safe for threads. A name two providers give, a name
 * the text of a specification cannot write as a name, and the words {@code body}, {@code json-items} and
 * {@code xml-items}, which are terms of a query, refuse every specification, with an error that names it.
 *
 * <p>What a query reads: a language that {@linkplain #readsInput() reads its input} gets the text of the query before
 * it in a pipeline (<code>jq '.next' | regex '[0-9]+'</code>). Any other language reads the document at hand: the
 * response, or an item that a split gave. It reads its own items as they are ({@link #isItem(Object)}), and any other
 * document from its bytes ({@link #parse(byte[])}): the response's body, or an item of another language as that
 * language {@linkplain #serialize(Object) wrote it}. So an item of one language passes to the queries of the next.
 *
 * <p>A text of the specification is input from outside: a provider never runs or fetches what a document names, and
 * its failure messages never show the document, which may hold a secret. A message may show the query's text, which
 * is the specification's.
 */
public interface QueryLanguage {

    /**
     * The name a specification writes the language by: a letter or an underscore, then letters, digits, {@code _} and
     * {@code -}.
     *
     * @return the name
     */
    String name();

    /**
     * The version of the language as a feature: a later minor only adds to what a query of it may be and give, and a
     * new major may change it.
     *
     * @return the version
     */
    FeatureVersion version();

    /**
     * What a query of the language is and what it reads, in a sentence or two, for people.
     *
     * @return the text
     */
    String meaning();

    /**
     * What a query of the language gives, and with which type, as a split and as a value, in a sentence or two.
     *
     * @return the text
     */
    String gives();

    /**
     * How a message names a query of the language, such as {@code jq query} or {@code regular expression}: "The jq
     * query ... does not compile".
     *
     * @return the words
     */
    String title();

    /**
     * Whether a query of the language reads the text of the query before it in a pipeline, which it must have, and not
     * the document at hand, as {@code regex} does. A query of any other language takes no input, and its text is never
     * a template: the engine refuses a <code>${</code> in it.
     *
     * @return {@code true} when it reads its input
     */
    boolean readsInput();

    /**
     * Whether a query of the language takes bindings, {@code with { name }}, which it reads as {@code $name}; the
     * engine checks their names and gives their values ({@link QueryBinding}).
     *
     * @return {@code true} when it takes bindings
     */
    boolean takesBindings();

    /**
     * Whether a query of the language can be the split of {@code items} or {@code each}, which gives a list of
     * items: {@code false} for a language whose every query gives one value, as {@code regex}. A language whose
     * queries split answers {@code true} even when one of its queries does not, as a CSS query that gives an
     * attribute: that query says so itself ({@link CompiledQuery#splits()}).
     *
     * @return {@code true} when a query of it can split
     */
    boolean splits();

    /**
     * Compiles a query. The engine compiles each text of a specification once, when the specification is checked, and
     * shares the compiled query between the threads of a run.
     *
     * @param text the query's text, as the specification writes it
     * @return the compiled query
     * @throws QuerySyntaxException if the text is not a query of the language
     */
    CompiledQuery compile(String text);

    /**
     * Whether a document is an item of this language, which its queries read as it is: one its split gave, or one
     * another part of dc gave in its form (a JSON node of {@code json-items} for jq, an XML document of
     * {@code xml-items} for XPath).
     *
     * @param document the document
     * @return {@code true} when the language reads it as it is
     */
    boolean isItem(Object document);

    /**
     * Reads a document from its bytes: a response's body, or an item of another language.
     *
     * @param bytes the bytes
     * @return the document as the queries of the language read it
     * @throws QueryException if the bytes are not a document of the language; neither its message nor a cause
     *                        shows them: the parser's failure is given by its class and place, never as the cause
     */
    Object parse(byte[] bytes);

    /**
     * Writes an item as the bytes that are stored for it, and that another language reads.
     *
     * @param item an item of this language
     * @return the bytes, of the {@link #contentType()}
     */
    byte[] serialize(Object item);

    /**
     * The content type of the bytes {@link #serialize(Object)} writes, such as {@code application/json} or
     * {@code text/html}.
     *
     * @return the content type
     */
    String contentType();

    /**
     * The {@code Accept} of a request whose answer queries of the language read, which dc sends when the text of the
     * specification sets none: the media types the language reads, as RFC 9110 12.5.1 writes them, such as
     * {@code text/html, application/xhtml+xml;q=0.9}. By default the {@link #contentType()}; a language that reads
     * more than the form it writes its items in says so here. A request whose answer queries of other kinds read as
     * well accepts anything, and a language that {@linkplain #readsInput() reads its input} is never asked.
     *
     * @return the value of the header, the same each time
     */
    default String accept() {
        return contentType();
    }
}
