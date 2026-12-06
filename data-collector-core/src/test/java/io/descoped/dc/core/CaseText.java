package io.descoped.dc.core;

import io.descoped.dc.core.CaseShape.Accept;
import io.descoped.dc.core.CaseShape.Format;
import io.descoped.dc.core.CaseShape.Item;
import io.descoped.dc.core.CaseShape.Key;
import io.descoped.dc.core.CaseShape.Paging;
import io.descoped.dc.core.CaseShape.Requests;
import io.descoped.dc.core.CaseShape.Retry;
import io.descoped.dc.core.CaseShape.Split;

import java.util.Locale;

/**
 * The text of the specification of a made-up case, as a file of {@code examples/specs} is written.
 * <p>
 * A {@code call} is the last step of its block, so no step after a call reads a response (X12, H3a); a feed's steps
 * are its items (X11); an {@code each} splits JSON only (X26). A call below an item
 * reads its argument from the document it is in (X13), and an {@code each} in the document's function splits the
 * document (I2): the source gives every document the fields and the parts of its item, so the item and the document
 * hold the same values. Each function takes what its call gives it, and the item's variable is passed by its name
 * alone. With a base parameter, the source's URL is that parameter and every URL is relative to it; with a header of
 * the specification, it is a header of the source, and the URLs are absolute.
 */
final class CaseText {

    /**
     * The topic of every case.
     */
    static final String TOPIC = "case";

    /**
     * The topic of the kept pages of every case.
     */
    static final String PAGES = TOPIC + "-pages";

    /**
     * The name of the header of the source, and of each function.
     */
    static final String CASE_HEADER = "X-Case";
    static final String FUNCTION_HEADER = "X-Function";

    /**
     * The status the {@code retry while} lines retry.
     */
    static final int RETRY_STATUS = 503;

    /**
     * The value of the error field that the {@code accept ... when} line takes.
     */
    static final String TAKEN = "gone";

    private static final String INDENT = "  ";
    private static final String BLOCK_END = "}\n";
    private static final String NAME = "name";

    private final CaseShape shape;
    private final StringBuilder text = new StringBuilder();

    private CaseText(CaseShape shape) {
        this.shape = shape;
    }

    /**
     * The text of a case's specification.
     *
     * @param shape the shape
     * @param title the title of the specification
     * @return the text
     */
    static String of(CaseShape shape, String title) {
        return new CaseText(shape).write(title);
    }

    private String write(String title) {
        line(0, "specification CASE \"" + title + "\" {");
        line(1, "uses api 1, jq 1, xpath 1, regex 1");
        line(1, "topic \"" + TOPIC + "\"");
        if (shape.requests().baseVariable()) {
            line(1, "parameter base = \"" + EngineCase.ORIGIN + "\"");
        }
        String source = shape.requests().baseVariable() ? "${base}" : EngineCase.ORIGIN;
        Requests requests = shape.requests();
        if (requests.specificationHeader() || requests.atOnce() > 0 || requests.perSecond() > 0) {
            line(1, "source \"" + source + "\" {");
            if (requests.specificationHeader()) {
                line(2, "header " + CASE_HEADER + " = \"case\"");
            }
            if (requests.atOnce() > 0 || requests.perSecond() > 0) {
                line(2, "limits {");
                if (requests.atOnce() > 0) {
                    line(3, "at most " + requests.atOnce() + " at once");
                }
                if (requests.perSecond() > 0) {
                    line(3, "at most " + requests.perSecond() + " per second");
                }
                line(2, "}");
            }
            line(1, BLOCK_END.trim());
        } else if (shape.requests().baseVariable()) {
            line(1, "source \"" + source + "\"");
        }
        text.append('\n');
        list();
        Item item = shape.item();
        String[] functions = {"doc", "ref", "ref2"};
        String[] paths = {"docs", "refs", "refs2"};
        for (int level = 1; level <= item.depth(); level++) {
            text.append('\n');
            fetch(level, functions[level - 1], paths[level - 1], level < item.depth() ? functions[level] : null);
        }
        text.append(BLOCK_END);
        return text.toString();
    }

    // the function of the list: a feed of pages, or one get
    private void list() {
        String url;
        String name;
        Paging paging = shape.paging();
        if (shape.feeds()) {
            name = "page";
            url = base() + (paging.byPosition() ? "/feed?from=${from}" : "/pages?page=${from}");
        } else {
            name = "list";
            url = base() + "/list";
        }
        line(1, (shape.feeds() ? "feed " : "get ") + name + " \"" + url + "\" {");
        functionHeader(name);
        if (shape.requests().retry() == Retry.PAGE) {
            retry();
        }
        if (shape.feeds()) {
            line(2, "start from = " + (paging.byPosition() ? 1 : 0));
        }
        items();
        if (shape.feeds()) {
            line(2, "next from = " + next());
            if (paging.stopWhen()) {
                // the source links a next page from every page; the feed stops at the page whose next is past the
                // last entry, or past the last page. The last page, which has no entries, ends the stream before
                // the stop is asked (N3a)
                line(2, "stop when " + next() + " "
                        + (paging.byPosition() ? "> " + shape.entries() : ">= " + shape.pages().size()));
            }
        }
        line(1, BLOCK_END.trim());
    }

    private void items() {
        Item item = shape.item();
        line(2, "items " + split() + " key " + key() + " {");
        if (item.variable()) {
            line(3, "var name = " + field(NAME, true));
        }
        if (item.store()) {
            store(3, "item", item.state());
        }
        if (item.each()) {
            each(3, "part");
        }
        if (item.depth() > 0) {
            line(3, "call doc(id = " + field("id", true) + (item.variable() ? ", " + NAME : "") + ")");
        }
        line(2, BLOCK_END.trim());
    }

    // a function that fetches a document of an item, at a level from 1 (the item's document) to 3
    private void fetch(int level, String function, String path, String next) {
        String argument = level == 1 ? "id" : function;
        boolean document = level == 1;
        Item item = shape.item();
        String method = document ? item.method().name().toLowerCase(Locale.ROOT) : "get";
        String parameters = document && item.variable() ? argument + ", " + NAME : argument;
        line(1, method + " " + function + "(" + parameters + ") \"" + base() + "/" + path + "/${" + argument + "}\" {");
        functionHeader(function);
        if (document) {
            body(item);
            if (shape.requests().retry() == Retry.DOCUMENT) {
                retry();
            }
            accept(shape.requests().accept());
        }
        store(2, document ? "document" : level == 2 ? "referral" : "referred", false);
        if (document && item.documentEach()) {
            each(2, "document-part");
        }
        if (next != null) {
            line(2, "call " + next + "(" + next + " = " + field(next, false) + ")");
        }
        line(1, BLOCK_END.trim());
    }

    private void body(Item item) {
        String name = item.variable() ? "${name}" : "doc";
        switch (item.body()) {
            case TEXT -> line(2, "body text \"id=${id}\"");
            case FORM -> line(2, "body form \"id=${id}&name=" + name + "\"");
            case MULTIPART -> {
                line(2, "part id = \"${id}\"");
                line(2, "part note file \"note.txt\" = \"a note of " + name + "\"");
            }
            case NONE -> {
                // no body
            }
        }
    }

    private void accept(Accept accept) {
        switch (accept) {
            case CODES -> line(2, "accept 200, 404");
            case WHEN -> {
                line(2, "accept 200");
                line(2, "accept 404 when " + (shape.format() == Format.JSON ? "jq '.error'" : "xpath '/doc/error'")
                        + " is \"" + TAKEN + "\"");
            }
            case NONE -> {
                // only 200
            }
        }
    }

    private void store(int depth, String key, boolean state) {
        if (!state) {
            line(depth, "store " + key);
            return;
        }
        line(depth, "store " + key + " with {");
        line(depth + 1, shape.item().variable() ? "name = \"${name}\"" : "kind = \"item\"");
        line(depth, BLOCK_END.trim());
    }

    private void each(int depth, String key) {
        line(depth, "each jq '.parts[]' {");
        line(depth + 1, "store " + key);
        line(depth, BLOCK_END.trim());
    }

    private void retry() {
        line(2, "retry while " + RETRY_STATUS + " every 5ms");
    }

    private void functionHeader(String function) {
        if (shape.requests().functionHeader()) {
            line(2, "header " + FUNCTION_HEADER + " = \"" + function + "\"");
        }
    }

    // what a URL starts with: nothing, relative to the source, with a base parameter; else the origin
    private String base() {
        return shape.requests().baseVariable() ? "" : EngineCase.ORIGIN;
    }

    private String split() {
        boolean json = shape.format() == Format.JSON;
        if (shape.split() == Split.STREAM) {
            return json ? "json-items" : "xml-items";
        }
        // a page without its items field is a shape of its own only with the optional iteration
        return json ? (shape.bare() >= 0 ? "jq '.items[]?'" : "jq '.items[]'") : "xpath '/feed/entry'";
    }

    private String key() {
        Key key = shape.key();
        return switch (key) {
            case QUERY -> field("id", true);
            case REGEX -> field("code", true) + " | regex '[0-9]+'";
            // XPath gives nodes only, so XML reads the key past the prefix of its code
            case SUM -> shape.format() == Format.JSON ? "jq '(.prev | tonumber) + 1'"
                    : "xpath '/entry/code' | regex '(?<=item-)[0-9]+'";
        };
    }

    // the query of a field: of the item, or of the document a nested call is in
    private String field(String name, boolean ofItem) {
        if (shape.format() == Format.JSON) {
            return "jq '." + name + "'";
        }
        return ofItem ? "xpath '/entry/" + name + "'" : "xpath '//" + name + "'";
    }

    private String next() {
        if (shape.format() == Format.JSON) {
            return "jq '.next'";
        }
        String parameter = shape.paging().byPosition() ? "from" : "page";
        return "xpath '/feed/link[@rel=\"next\"]/@href' | regex '(?<=[?&]" + parameter + "=)[^&]*'";
    }

    private void line(int depth, String line) {
        text.append(INDENT.repeat(depth)).append(line).append('\n');
    }
}
