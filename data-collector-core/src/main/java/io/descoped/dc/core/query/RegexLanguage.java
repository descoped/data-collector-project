package io.descoped.dc.core.query;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.query.CompiledQuery;
import io.descoped.dc.api.query.QueryBinding;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.api.query.QuerySyntaxException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * The query language {@code regex}, a Java regular expression: it reads the text of the query before it in a pipeline
 * and gives the whole first match, or {@code null} when nothing matches. It takes no binding, and splits nothing.
 */
public final class RegexLanguage implements QueryLanguage {

    /**
     * Creates the language; the service loader finds it.
     */
    public RegexLanguage() {
        // the language keeps no state
    }

    @Override
    public String name() {
        return "regex";
    }

    @Override
    public String title() {
        return "regular expression";
    }

    @Override
    public FeatureVersion version() {
        return FeatureVersion.of(1);
    }

    @Override
    public String meaning() {
        return "A Java regular expression that reads the text of the query before it in a pipeline, which"
                + " it must have.";
    }

    @Override
    public String gives() {
        return "Text: the whole first match, or nothing when nothing matches. It splits nothing.";
    }

    @Override
    public boolean readsInput() {
        return true;
    }

    @Override
    public boolean takesBindings() {
        return false;
    }

    @Override
    public boolean splits() {
        return false;
    }

    @Override
    public CompiledQuery compile(String text) {
        try {
            return new Query(Pattern.compile(text));
        } catch (PatternSyntaxException e) {
            int index = e.getIndex();
            String problem = index < 0 ? e.getDescription() : e.getDescription() + " near index " + index;
            Diagnostic.Range range = index < 0 ? null
                    : new Diagnostic.Range(Math.min(index, text.length()), Math.min(index + 1, text.length()));
            throw new QuerySyntaxException(problem, range, e);
        }
    }

    // a regular expression reads text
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

    // a compiled regular expression, immutable and safe for threads
    private record Query(Pattern pattern) implements CompiledQuery {

        // a regular expression gives one value
        @Override
        public boolean splits() {
            return false;
        }

        // group 0 of the first match in the text, or null
        @Override
        public Object value(Object document, List<QueryBinding> bindings) {
            Matcher matcher = pattern.matcher((CharSequence) document);
            return matcher.find() ? matcher.group(0) : null;
        }

        @Override
        public String toString() {
            return "regular expression";
        }
    }
}
