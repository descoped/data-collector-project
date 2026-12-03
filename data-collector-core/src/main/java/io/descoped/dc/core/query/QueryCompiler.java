package io.descoped.dc.core.query;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.el.ExpressionCompiler;
import net.thisptr.jackson.jq.JsonQuery;
import net.thisptr.jackson.jq.Version;
import net.thisptr.jackson.jq.Versions;
import net.thisptr.jackson.jq.exception.JsonQueryException;

import javax.xml.XMLConstants;
import javax.xml.namespace.NamespaceContext;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;
import java.util.Collections;
import java.util.Iterator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Compiles the query texts of a specification: a jq query (jq 1.6) to a {@link JsonQuery}, a regular expression to a
 * {@link Pattern}, both immutable and shared by the threads of a run; an XPath expression is checked only, since a
 * compiled {@code javax.xml.xpath.XPathExpression} is not safe for threads and its prefixes are resolved with the
 * document it is evaluated on. A text that does not compile throws {@link QuerySyntaxException}.
 * <p>
 * A query text is never a template: a <code>${</code> in a jq or an XPath text is an error ({@value #TEMPLATE}) when
 * the specification is compiled, and a value of the run reaches a query through a binding ({@link QueryBindings}).
 */
public final class QueryCompiler {

    /**
     * The code of a query text that does not compile.
     */
    public static final String SYNTAX = "query.syntax";
    /**
     * The code of a jq or an XPath text that holds a <code>${</code>, as a template would.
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

    /**
     * The jq language the queries are compiled for.
     */
    static final Version JQ_VERSION = Versions.JQ_1_6;

    private static final String TEMPLATE_START = "${";
    // where jq's parser and lexer say they found a problem
    private static final Pattern JQ_POSITION = Pattern.compile("at line (\\d+), column (\\d+)");
    private static final String JQ_END = "Encountered \"<EOF>\"";
    // a name both jq and XPath read after a $
    private static final Pattern BINDING = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private QueryCompiler() {
    }

    /**
     * Compiles a jq query.
     *
     * @param text the query
     * @return the compiled query, immutable and safe for threads
     * @throws QuerySyntaxException if the query does not compile
     */
    public static JsonQuery jq(String text) {
        try {
            return JsonQuery.compile(text, JQ_VERSION);
        } catch (JsonQueryException e) {
            // the parser's message is a line with the problem and its place, then the tokens it expected
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            String problem = String.valueOf(cause.getMessage()).lines().findFirst().orElse("").strip();
            throw new QuerySyntaxException("jq query", text, problem, jqRange(text, problem), e);
        }
    }

    /**
     * Compiles a regular expression.
     *
     * @param text the regular expression
     * @return the pattern, immutable and safe for threads
     * @throws QuerySyntaxException if the regular expression does not compile
     */
    public static Pattern regex(String text) {
        try {
            return Pattern.compile(text);
        } catch (PatternSyntaxException e) {
            int index = e.getIndex();
            String problem = index < 0 ? e.getDescription() : e.getDescription() + " near index " + index;
            Diagnostic.Range range = index < 0 ? null
                    : new Diagnostic.Range(Math.min(index, text.length()), Math.min(index + 1, text.length()));
            throw new QuerySyntaxException("regular expression", text, problem, range, e);
        }
    }

    /**
     * Checks that an XPath expression compiles, with any prefix and any variable taken as declared: the document an
     * expression is evaluated on declares its prefixes, and its bindings give its variables.
     *
     * @param text the XPath expression
     * @throws QuerySyntaxException if the expression does not compile
     */
    public static void checkXPath(String text) {
        javax.xml.xpath.XPath xpath = XPathFactory.newInstance().newXPath();
        xpath.setNamespaceContext(AnyPrefix.INSTANCE);
        xpath.setXPathVariableResolver(name -> "");
        try {
            xpath.compile(text);
        } catch (XPathExpressionException e) {
            // the library says what is wrong, but not where
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw new QuerySyntaxException("XPath query", text, String.valueOf(cause.getMessage()), null, e);
        }
    }

    /**
     * Where a query text holds a <code>${</code>, as a template would: from it to the brace that closes it, as the
     * expression scanner reads it ({@link ExpressionCompiler}), or the <code>${</code> alone when no brace does.
     *
     * @param text the query text
     * @return the range of the first one, or {@code null} when the text holds none
     */
    public static Diagnostic.Range templateRange(String text) {
        int start = text == null ? -1 : text.indexOf(TEMPLATE_START);
        if (start < 0) {
            return null;
        }
        int end = ExpressionCompiler.expressionEnd(text, start);
        return new Diagnostic.Range(start, end < 0 ? start + TEMPLATE_START.length() : end);
    }

    /**
     * Whether a query can read a binding of this name as {@code $name}: a letter or an underscore, then letters,
     * digits and underscores. jq reads {@code $a-b} as a subtraction, so other names are not allowed in either
     * language.
     *
     * @param name the binding's name
     * @return whether it is a name a query can read
     */
    public static boolean isBindingName(String name) {
        return name != null && BINDING.matcher(name).matches();
    }

    // the character at the line and the column jq gives, or the end of the text when the problem is that it ended
    private static Diagnostic.Range jqRange(String text, String problem) {
        if (problem.startsWith(JQ_END)) {
            return new Diagnostic.Range(text.length(), text.length());
        }
        Matcher position = JQ_POSITION.matcher(problem);
        if (!position.find()) {
            return null;
        }
        int line = Integer.parseInt(position.group(1));
        int column = Integer.parseInt(position.group(2));
        int offset = 0;
        for (int at = 1; at < line && offset >= 0; at++) {
            offset = nextLine(text, offset);
        }
        if (offset < 0 || offset + column - 1 >= text.length()) {
            return null;
        }
        return new Diagnostic.Range(offset + column - 1, offset + column);
    }

    // the offset of the line after the one at the offset, as jq's parser counts lines (\n, \r or \r\n), or -1
    private static int nextLine(String text, int offset) {
        for (int at = offset; at < text.length(); at++) {
            char c = text.charAt(at);
            if (c == '\n') {
                return at + 1;
            }
            if (c == '\r') {
                return at + 1 < text.length() && text.charAt(at + 1) == '\n' ? at + 2 : at + 1;
            }
        }
        return -1;
    }

    // a namespace context in which every prefix is declared
    private static final class AnyPrefix implements NamespaceContext {

        static final AnyPrefix INSTANCE = new AnyPrefix();

        @Override
        public String getNamespaceURI(String prefix) {
            return prefix.equals(XMLConstants.DEFAULT_NS_PREFIX) ? XMLConstants.NULL_NS_URI : "urn:any:" + prefix;
        }

        @Override
        public String getPrefix(String namespaceURI) {
            return null;
        }

        @Override
        public Iterator<String> getPrefixes(String namespaceURI) {
            return Collections.emptyIterator();
        }
    }
}
