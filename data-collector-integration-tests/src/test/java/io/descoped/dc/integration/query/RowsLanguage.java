package io.descoped.dc.integration.query;

import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.query.CompiledQuery;
import io.descoped.dc.api.query.QueryBinding;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.api.query.QuerySyntaxException;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * A query language of the tests, {@code rows}, registered in this module's test resources as a deployment registers
 * its own: one class and one line in {@code META-INF/services}. A document is text, and a query is the start of a
 * line: as a split, <code>rows 'book '</code> gives each line that starts with it, an item of its own; as a value,
 * the rest of the first such line, or {@code null}. It is at version {@code 1.2}, so a text that writes
 * {@code uses ... rows 1} reads, as one for an earlier minor does.
 */
public final class RowsLanguage implements QueryLanguage {

    @Override
    public String name() {
        return "rows";
    }

    @Override
    public String title() {
        return "rows query";
    }

    @Override
    public FeatureVersion version() {
        return new FeatureVersion(1, 2);
    }

    @Override
    public String meaning() {
        return "A language of the tests that reads a text document line by line, each line a row.";
    }

    @Override
    public String gives() {
        return "As a split, each line is an item; as a value, text.";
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
