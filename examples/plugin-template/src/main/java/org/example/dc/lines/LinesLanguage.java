package org.example.dc.lines;

import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.query.CompiledQuery;
import io.descoped.dc.api.query.QueryBinding;
import io.descoped.dc.api.query.QuerySyntaxException;
import io.descoped.dc.api.query.QueryLanguage;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * The query language {@code lines}: a document is text, and a query is the start of a line. As a split,
 * {@code items lines 'book '} gives each line that starts with it, an item of its own; as a value, {@code lines 'id='}
 * gives the rest of the first such line, or {@code null} when no line starts with it.
 */
public final class LinesLanguage implements QueryLanguage {

    /**
     * Creates the language, as the service loader does.
     */
    public LinesLanguage() {
        // a provider's constructor is cheap: dc makes one to read its name
    }

    @Override
    public String name() {
        return "lines";
    }

    @Override
    public String title() {
        return "lines query";
    }

    @Override
    public FeatureVersion version() {
        return new FeatureVersion(1, 0);
    }

    @Override
    public String meaning() {
        return "Reads a text document as its lines: a query is the start of a line.";
    }

    @Override
    public String gives() {
        return "As a split, each line that starts with the query is an item; as a value, the rest of the first such"
                + " line, as a string.";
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
        if (text.isEmpty()) {
            throw new QuerySyntaxException("the start of a line is empty", null, null);
        }
        if (text.contains("\n") || text.contains("\r")) {
            int at = Math.max(text.indexOf('\n'), text.indexOf('\r'));
            throw new QuerySyntaxException("the start of a line contains a line break",
                    new QuerySyntaxException.Range(at, at + 1), null);
        }
        return new CompiledQuery() {
            @Override
            public List<?> split(Object document, List<QueryBinding> bindings) {
                return ((String) document).lines().filter(line -> line.startsWith(text)).toList();
            }

            @Override
            public Object value(Object document, List<QueryBinding> bindings) {
                return ((String) document).lines().filter(line -> line.startsWith(text))
                        .map(line -> line.substring(text.length())).findFirst().orElse(null);
            }
        };
    }

    @Override
    public boolean isItem(Object document) {
        return document instanceof String;
    }

    @Override
    public Object parse(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    @Override
    public byte[] serialize(Object item) {
        return ((String) item).getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public String contentType() {
        return "text/plain";
    }
}
