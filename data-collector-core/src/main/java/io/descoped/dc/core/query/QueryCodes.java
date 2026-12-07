package io.descoped.dc.core.query;

import io.descoped.dc.api.plan.Diagnostic;

import java.util.regex.Pattern;

/**
 * The codes of a query of a specification that the compile of the model refuses, and the rules of a query's text that
 * hold for every language: a query of a language that reads the document is never a template, so a <code>${</code> in
 * its text is an error ({@value #TEMPLATE}) when the specification is compiled, and a value of the run reaches a query
 * through a binding ({@link QueryBindings}), whose name the query reads as {@code $name}.
 */
public final class QueryCodes {

    /**
     * The code of a query text that does not compile.
     */
    public static final String SYNTAX = "query.syntax";
    /**
     * The code of the split of an {@code items} or an {@code each} step that splits nothing: a query that gives one
     * value (a regular expression, a CSS query that gives an attribute), the response body, a name or a literal.
     */
    public static final String NOT_A_SPLIT = "query.not-a-split";
    /**
     * The code of a query text that holds a <code>${</code>, as a template would.
     */
    public static final String TEMPLATE = "query.template";
    /**
     * The code of a binding on a query that is evaluated without the run's variables.
     */
    public static final String BINDING_OUT_OF_SCOPE = "query.binding-out-of-scope";
    /**
     * The code of a binding whose name a query cannot read as {@code $name}.
     */
    public static final String BINDING_NAME = "query.binding-name";

    private static final String TEMPLATE_START = "${";
    // a name both jq and XPath read after a $
    private static final Pattern BINDING = Pattern.compile("[A-Za-z_]\\w*");

    /**
     * A query of a binary document (PDF, Office, an image, a gzip or ZIP file, other binary content), which a run
     * refuses before the query reads it.
     */
    public static final String BINARY_DOCUMENT = "query.binary-document";

    private QueryCodes() {
    }

    /**
     * Where a query text holds a <code>${</code>, as a template would: from it to the first <code>}</code> after it,
     * or the <code>${</code> alone when none follows.
     *
     * @param text the query text
     * @return the range of the first one, or {@code null} when the text holds none
     */
    public static Diagnostic.Range templateRange(String text) {
        int start = text == null ? -1 : text.indexOf(TEMPLATE_START);
        if (start < 0) {
            return null;
        }
        int close = text.indexOf('}', start + TEMPLATE_START.length());
        return new Diagnostic.Range(start, close < 0 ? start + TEMPLATE_START.length() : close + 1);
    }

    /**
     * Whether a query can read a binding of this name as {@code $name}: a letter or an underscore, then letters,
     * digits and underscores. jq reads {@code $a-b} as a subtraction, so other names are not allowed in any language.
     *
     * @param name the binding's name
     * @return whether it is a name a query can read
     */
    public static boolean isBindingName(String name) {
        return name != null && BINDING.matcher(name).matches();
    }
}
