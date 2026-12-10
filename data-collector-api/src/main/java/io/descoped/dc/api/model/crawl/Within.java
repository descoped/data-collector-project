package io.descoped.dc.api.model.crawl;

import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.core.ModelCollections;

import java.util.List;
import java.util.Objects;

/**
 * A prefix of the scope of a {@link Crawl}, and the prefixes under it the scope leaves out: plain prefixes of the
 * canonical form of a URL, so {@code "/docs/"} is a folder and {@code "/docs"} also takes {@code /docs-old}.
 *
 * @param prefix the prefix
 * @param except the prefixes under it the scope leaves out, in the order written
 */
public record Within(Value prefix, List<Value> except) {

    /**
     * Creates the prefix, with an unmodifiable copy of its excepts.
     *
     * @param prefix the prefix
     * @param except the prefixes it leaves out
     * @throws NullPointerException if the prefix or the list is {@code null}, or the list holds {@code null}
     */
    public Within {
        Objects.requireNonNull(prefix, "prefix");
        except = ModelCollections.list(except, "except");
    }

    /**
     * How many prefixes it leaves out, without a prefix: each may read a parameter.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "Within[except=" + except.size() + "]";
    }
}
