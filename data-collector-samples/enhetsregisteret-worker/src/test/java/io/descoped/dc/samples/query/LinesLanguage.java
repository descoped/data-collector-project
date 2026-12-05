package io.descoped.dc.samples.query;

import io.descoped.dc.api.query.CompiledQuery;
import io.descoped.dc.api.query.QueryBinding;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.api.query.QuerySyntaxException;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * A query language of the tests, {@code lines}, registered in this module's test resources as a deployment registers
 * its own: one class and one line in {@code META-INF/services}. A document is text, and a query is the start of a
 * line: as a split, <code>lines 'book '</code> gives each line that starts with it, an item of its own; as a value,
 * the rest of the first such line, or {@code null}.
 */
public final class LinesLanguage implements QueryLanguage {

    @Override
    public String name() {
        return "lines";
    }

    @Override
    public String title() {
        return "lines query";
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
