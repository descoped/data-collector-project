package io.descoped.dc.core.crawl;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The scope of a crawl: its {@code within} lines, each a prefix and the prefixes it excepts, all in their canonical
 * form ({@link CanonicalUrl}). A URL is in scope when its canonical form starts with the prefix of a line and with
 * none of that line's excepts. The prefixes are plain text: {@code /docs/} is a folder, and {@code /docs} also takes
 * {@code /docs-old}. Every prefix names its origin, so the origins of a crawl are known before it runs.
 *
 * @param lines the lines, in the order written
 */
public record Scope(List<Line> lines) {

    /**
     * Creates the scope, with an unmodifiable copy of the lines.
     *
     * @param lines the lines, at least one
     * @throws NullPointerException     if the lines are {@code null}
     * @throws IllegalArgumentException if there is none
     */
    public Scope {
        lines = List.copyOf(lines);
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("A scope has at least one within line");
        }
    }

    /**
     * Whether a URL is in the scope.
     *
     * @param canonical the canonical form of the URL
     * @return {@code true} when a line takes it and none of that line's excepts does
     */
    public boolean contains(String canonical) {
        return lines.stream().anyMatch(line -> line.contains(canonical));
    }

    /**
     * Whether a URL outside the scope is under a line's prefix and one of that line's excepts: left out on purpose,
     * where any other URL outside is a link out.
     *
     * @param canonical the canonical form of the URL
     * @return {@code true} when no line takes it and a line's prefix does
     */
    public boolean excepts(String canonical) {
        return !contains(canonical) && lines.stream().anyMatch(line -> canonical.startsWith(line.prefix()));
    }

    /**
     * The origins of the scope: the origin of each line's prefix, in the order written, each once.
     *
     * @return the origins, as {@link CanonicalUrl#origin(String)} gives them
     */
    public List<String> origins() {
        Set<String> origins = new LinkedHashSet<>();
        lines.forEach(line -> origins.add(CanonicalUrl.origin(line.prefix())));
        return List.copyOf(origins);
    }

    /**
     * Whether the scope reaches under a prefix: some URL under it is in scope.
     *
     * @param canonical the canonical form of the prefix
     * @return {@code true} when a line's prefix starts with it, or it starts with a line's prefix and is not under one
     *         of that line's excepts
     */
    public boolean overlaps(String canonical) {
        return lines.stream().anyMatch(line -> line.prefix().startsWith(canonical) || line.contains(canonical));
    }

    /**
     * A {@code within} line: a prefix and the prefixes it leaves out, each canonical.
     *
     * @param prefix the prefix
     * @param except the prefixes it leaves out
     */
    public record Line(String prefix, List<String> except) {

        /**
         * Creates the line, with an unmodifiable copy of the excepts.
         *
         * @param prefix the prefix
         * @param except the excepts
         * @throws NullPointerException if an argument is {@code null}
         */
        public Line {
            Objects.requireNonNull(prefix, "prefix");
            except = List.copyOf(except);
        }

        /**
         * Whether the line takes a URL.
         *
         * @param canonical the canonical form of the URL
         * @return {@code true} when the URL starts with the prefix and with none of the excepts
         */
        public boolean contains(String canonical) {
            return canonical.startsWith(prefix) && except.stream().noneMatch(canonical::startsWith);
        }
    }
}
