package io.descoped.dc.query.css;

import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.query.CompiledQuery;
import io.descoped.dc.api.query.QueryBinding;
import io.descoped.dc.api.query.QueryException;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.api.query.QuerySyntaxException;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Evaluator;
import org.jsoup.select.QueryParser;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The query language {@code css}: a CSS selector, as jsoup reads it, on an HTML document. The text is a selector, and
 * may end with <code>::attr(name)</code>:
 * <ul>
 *   <li>as a split, <code>css 'ul.books &gt; li'</code> gives each element the selector finds, in the document's order,
 *       each an item of its own: a query on an item reads the element and what is in it, and the item is stored as
 *       the element's HTML ({@code text/html});</li>
 *   <li>as a value, <code>css 'h2'</code> gives the text of the first element found, with its white space joined as
 *       a browser shows it, and <code>css 'a.next::attr(href)'</code> the value of that element's attribute; an
 *       element or an attribute that is not there gives {@code null}.</li>
 * </ul>
 * A query that gives an attribute splits nothing. The language takes no bindings and reads no input.
 * <p>
 * The document is HTML from outside: jsoup parses it as a browser would, in the charset its bytes or its
 * {@code <meta>} name (UTF-8 if none), and nothing in it is run or fetched: no script, no linked resource, and no
 * relative link is made absolute. A failure never shows the document.
 */
public final class CssLanguage implements QueryLanguage {

    // a selector, then ::attr(name) at the end
    private static final Pattern ATTRIBUTE = Pattern.compile("(.*)::attr\\(([^()]*)\\)\\s*", Pattern.DOTALL);
    // the name of an attribute of HTML: no space, quote, '>', '/' or '='
    private static final Pattern ATTRIBUTE_NAME = Pattern.compile("[^\\s\"'>/=]+");
    private static final String HTML = "text/html";

    /**
     * Creates the language; the service loader finds it.
     */
    public CssLanguage() {
        // the language keeps no state
    }

    @Override
    public String name() {
        return "css";
    }

    @Override
    public String title() {
        return "CSS query";
    }

    @Override
    public FeatureVersion version() {
        return FeatureVersion.of(1);
    }

    @Override
    public String meaning() {
        return "A CSS selector, evaluated by jsoup on the current HTML document, parsed as a browser parses it; dc "
                + "runs no script and fetches nothing from the document. A selector that ends in ::attr(name) reads an "
                + "attribute.";
    }

    @Override
    public String gives() {
        return "As a split, each matched element is an item, stored as its HTML. As a value, a string: the text of the "
                + "first matched element, with white space collapsed as a browser renders it, or with ::attr(name) the "
                + "attribute; a missing element or attribute returns no value. A query that returns an attribute "
                + "cannot split.";
    }

    @Override
    public boolean readsInput() {
        return false;
    }

    @Override
    public boolean takesBindings() {
        return false;
    }

    @Override
    public boolean splits() {
        return true;
    }

    @Override
    public CompiledQuery compile(String text) {
        String selector = text;
        String attribute = null;
        Matcher matcher = ATTRIBUTE.matcher(text);
        if (matcher.matches()) {
            selector = matcher.group(1);
            attribute = matcher.group(2).strip();
            if (!ATTRIBUTE_NAME.matcher(attribute).matches()) {
                throw new QuerySyntaxException("::attr( ) names no attribute",
                        new QuerySyntaxException.Range(matcher.start(2), matcher.end(2)), null);
            }
        }
        if (selector.isBlank()) {
            throw new QuerySyntaxException("the selector is empty", null, null);
        }
        try {
            return new Query(QueryParser.parse(selector), attribute);
        } catch (IllegalArgumentException | IllegalStateException e) {
            // jsoup's parser fails with a SelectorParseException (an IllegalStateException; also for the regular
            // expression of :matches( )) and its validation (p:contains() without text) with an
            // IllegalArgumentException; their messages name the selector alone, the specification's own text, and
            // say what is wrong, but not where
            throw new QuerySyntaxException(String.valueOf(e.getMessage()), null, e);
        }
    }

    @Override
    public boolean isItem(Object document) {
        return document instanceof Element;
    }

    @Override
    public Object parse(byte[] bytes) {
        try (InputStream in = new ByteArrayInputStream(bytes)) {
            Document document = Jsoup.parse(in, null, "");
            // an item is written as it was in the page, in UTF-8
            document.outputSettings().prettyPrint(false).charset(StandardCharsets.UTF_8);
            return document;
        } catch (IOException | RuntimeException e) {
            // the size and the type of the page and the class of jsoup's failure, never its content, and jsoup's
            // failure, whose message may show a part of the page, not as the cause
            throw new QueryException("Error parsing " + (bytes == null ? "no body" : bytes.length + " bytes") + ", "
                    + HTML + ": " + e.getClass().getSimpleName());
        }
    }

    @Override
    public byte[] serialize(Object item) {
        return ((Element) item).outerHtml().getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public String contentType() {
        return HTML;
    }

    @Override
    public String accept() {
        return "text/html, application/xhtml+xml;q=0.9";
    }

    /**
     * A compiled CSS query: jsoup's evaluator of the selector, which serves every thread, and the attribute it gives,
     * if any.
     *
     * @param selector  the selector
     * @param attribute the name of the attribute, or {@code null} for the text
     */
    private record Query(Evaluator selector, String attribute) implements CompiledQuery {

        // each element of its own, so the items of a page share nothing and run at once
        @Override
        public List<?> split(Object document, List<QueryBinding> bindings) {
            if (attribute != null) {
                throw new UnsupportedOperationException("A CSS query that gives an attribute splits nothing: split by the"
                        + " selector alone");
            }
            return ((Element) document).select(selector).stream().map(Element::clone).toList();
        }

        // a query that gives an attribute gives one value
        @Override
        public boolean splits() {
            return attribute == null;
        }

        @Override
        public Object value(Object document, List<QueryBinding> bindings) {
            Element found = ((Element) document).selectFirst(selector);
            if (found == null) {
                return null;
            }
            if (attribute == null) {
                return found.text();
            }
            return found.hasAttr(attribute) ? found.attr(attribute) : null;
        }

        @Override
        public String toString() {
            return "CSS query";
        }
    }
}
