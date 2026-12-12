package io.descoped.dc.query.css.tests;

import io.descoped.dc.api.query.CompiledQuery;
import io.descoped.dc.api.query.QueryBinding;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.api.query.QuerySyntaxException;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The query language {@code css}: a selector splits an HTML page into its elements, each an item of its own that is
 * written as its HTML; a value is the text of the first element found or, with <code>::attr(name)</code>, its
 * attribute; a text that is not a selector is a syntax error. Nothing of the page is run or fetched, and no failure
 * shows the page.
 */
class CssLanguageTest {

    static final List<QueryBinding> NONE = List.of();
    // the provider the module names, which the tests reach only through the service
    static final String CSS_LANGUAGE = "io.descoped.dc.query.css.CssLanguage";
    static final String PAGE = """
            <!doctype html>
            <html><head><title>Books</title><script>document.title = 'run';</script>
            <link rel="stylesheet" href="https://styles.example.test/site.css"></head>
            <body>
            <ul class="books">
              <li class="book" data-id="b1"><h2>Dune  <small>(1965)</small></h2><a href="/books/b1">More</a></li>
              <li class="book" data-id="b2"><h2>Emma &amp; me</h2><a href="/books/b2">More</a></li>
            </ul>
            <a rel="next" href="/books?page=2">Next</a>
            </body></html>
            """;

    final QueryLanguage css = Css.language();

    Object page() {
        return css.parse(PAGE.getBytes(StandardCharsets.UTF_8));
    }

    // registered for the module path (provides) and for the class path (META-INF/services)
    @Test
    void thatTheLanguageIsRegisteredUnderItsName() throws Exception {
        Module module = css.getClass().getModule();
        assertTrue(module.isNamed());
        assertTrue(module.getDescriptor().provides().stream().anyMatch(provides ->
                provides.service().equals(QueryLanguage.class.getName())
                        && provides.providers().equals(List.of(CSS_LANGUAGE))));
        try (InputStream services = css.getClass().getResourceAsStream(
                "/META-INF/services/" + QueryLanguage.class.getName())) {
            assertEquals(CSS_LANGUAGE, new String(services.readAllBytes(), StandardCharsets.UTF_8).strip());
        }
        assertEquals("css", css.name());
        assertEquals("CSS query", css.title());
        assertFalse(css.readsInput());
        assertFalse(css.takesBindings());
        assertEquals("text/html", css.contentType());
    }

    @Test
    void thatASplitGivesEachElementAsAnItemOfItsOwn() {
        List<?> items = css.compile("ul.books > li.book").split(page(), NONE);

        assertEquals(2, items.size());
        assertTrue(css.isItem(items.getFirst()));
        assertEquals("<li class=\"book\" data-id=\"b1\"><h2>Dune  <small>(1965)</small></h2><a href=\"/books/b1\">More</a></li>",
                new String(css.serialize(items.getFirst()), StandardCharsets.UTF_8), "as it was in the page");
        // a query on an item reads the element itself and what is in it, and nothing beside it
        CompiledQuery id = css.compile("li::attr(data-id)");
        assertEquals("b1", id.value(items.getFirst(), NONE));
        assertEquals("b2", id.value(items.get(1), NONE));
        assertNull(css.compile("a[rel=next]").value(items.getFirst(), NONE));
    }

    // an item written by another language, or by this one, is read from its bytes
    @Test
    void thatAnItemIsReadFromItsBytes() {
        Object item = css.compile("li.book").split(page(), NONE).get(1);
        Object read = css.parse(css.serialize(item));
        assertEquals("Emma & me", css.compile("h2").value(read, NONE));
        assertEquals("b2", css.compile("li::attr(data-id)").value(read, NONE));
    }

    @Test
    void thatAValueIsTheTextOrTheAttributeOfTheFirstElement() {
        Object page = page();
        assertEquals("Dune (1965)", css.compile("li.book h2").value(page, NONE), "white space joined");
        assertEquals("/books?page=2", css.compile("a[rel=next]::attr(href)").value(page, NONE));
        assertEquals("/books?page=2", css.compile("a[rel=next]::attr( HREF )").value(page, NONE));
        assertNull(css.compile("a[rel=prev]::attr(href)").value(page, NONE), "no element");
        assertNull(css.compile("a[rel=next]::attr(title)").value(page, NONE), "no attribute");
        assertEquals("", css.compile("ul::attr(class)").value(css.parse(
                "<ul class=''></ul>".getBytes(StandardCharsets.UTF_8)), NONE), "an empty attribute");
    }

    // the script is text, the stylesheet a link: nothing is run or fetched, and no relative link made absolute
    @Test
    void thatNothingOfThePageIsRunOrFetched() {
        Object page = page();
        assertEquals("Books", css.compile("title").value(page, NONE));
        assertEquals("document.title = 'run';", ((Element) css.compile("script").split(page, NONE)
                .getFirst()).data());
        assertNull(css.compile("a[rel=next]::attr(abs:href)").value(page, NONE));
    }

    @Test
    void thatAQueryThatGivesAnAttributeSplitsNothing() {
        CompiledQuery attribute = css.compile("a::attr(href)");
        Object page = page();
        UnsupportedOperationException failure = assertThrows(UnsupportedOperationException.class,
                () -> attribute.split(page, NONE));
        assertEquals("A CSS query that gives an attribute splits nothing: split by the selector alone",
                failure.getMessage());
    }

    @Test
    void thatATextThatIsNoSelectorIsASyntaxError() {
        QuerySyntaxException open = assertThrows(QuerySyntaxException.class, () -> css.compile("li["));
        assertEquals("Did not find balanced marker at ''", open.problem());
        assertNull(open.range(), "jsoup does not say where");

        QuerySyntaxException empty = assertThrows(QuerySyntaxException.class, () -> css.compile("::attr(href)"));
        assertEquals("the selector is empty", empty.problem());

        QuerySyntaxException name = assertThrows(QuerySyntaxException.class, () -> css.compile("a::attr(a b)"));
        assertEquals("::attr( ) names no attribute", name.problem());
        assertEquals(new QuerySyntaxException.Range(8, 11), name.range());

        QuerySyntaxException elsewhere = assertThrows(QuerySyntaxException.class, () -> css.compile("a::attr(href) b"));
        assertTrue(elsewhere.problem().contains("unknown node type '::attr'"), elsewhere.problem());

        // jsoup's validation of an argument and a regular expression of :matches( ) that does not compile; jsoup 1.24.1
        // gives both as its SelectorParseException, an earlier one gave an IllegalArgumentException, and either is a
        // syntax error
        QuerySyntaxException contains = assertThrows(QuerySyntaxException.class, () -> css.compile("p:contains()"));
        assertEquals(":contains(text) query must not be empty", contains.problem());
        assertNull(contains.range());

        QuerySyntaxException matches = assertThrows(QuerySyntaxException.class, () -> css.compile("p:matches([)"));
        assertTrue(matches.problem().startsWith("Pattern syntax error: "), matches.problem());
        assertNull(matches.range());
    }

    // a query that gives an attribute gives one value, which the check refuses as a split
    @Test
    void thatOnlyAQueryWithoutAnAttributeSplits() {
        assertTrue(css.compile("li.book").splits());
        assertFalse(css.compile("li.book::attr(data-id)").splits());
    }

    // one compiled query serves the items of a page at once
    @Test
    void thatACompiledQueryServesManyThreads() throws Exception {
        List<?> items = css.compile("li.book").split(page(), NONE);
        CompiledQuery title = css.compile("h2");
        try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
            List<Callable<Object>> reads = new ArrayList<>();
            for (int i = 0; i < 200; i++) {
                Object item = items.get(i % 2);
                reads.add(() -> title.value(item, NONE));
            }
            List<Future<Object>> results = pool.invokeAll(reads);
            for (int i = 0; i < results.size(); i++) {
                assertEquals(i % 2 == 0 ? "Dune (1965)" : "Emma & me", results.get(i).get());
            }
        }
        assertInstanceOf(String.class, title.value(items.getFirst(), NONE));
    }
}
