package io.descoped.dc.dsl.crawl;

import io.descoped.dc.dsl.syntax.CrawlLine;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Value;

import java.util.List;

/**
 * <code>within prefix except prefix, ...</code>, the <code>except</code> optional: a prefix of the scope of a crawl,
 * and the prefixes under it the scope leaves out.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param prefix the prefix
 * @param except the prefixes it leaves out, in order; empty without <code>except</code>
 */
public record Within(Span span, Trivia trivia, Value prefix, List<Value> except) implements CrawlLine {

    /**
     * Creates the node; the list is copied.
     *
     * @param span   where it is in the text
     * @param trivia the comments and blank lines around it
     * @param prefix the prefix
     * @param except the prefixes it leaves out, in order
     */
    public Within {
        except = List.copyOf(except);
    }
}
