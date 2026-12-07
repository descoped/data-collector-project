package io.descoped.dc.core.crawl;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What {@code robots.txt} says to a crawl, origin by origin, with the crawl's override ({@code robots allow}): a URL
 * its origin's file allows is allowed; one it disallows is allowed when a prefix of the override takes it, and is
 * then overridden; any other is disallowed. A prefix that is an origin's root ({@code https://example.no/}) bypasses
 * that origin's file: one that could not be read allows every URL of it, as overridden.
 * <p>
 * The override applies only on a host the operator lists ({@link #permitted}); the crawl checks that before it sends
 * anything. Not thread-safe: the files are added at the start of a run, before the crawl's threads read them.
 */
public final class RobotsRules {

    /**
     * What {@code robots.txt} and the override say of a URL.
     */
    public enum Verdict {
        /**
         * Its origin's file allows it.
         */
        ALLOWED,
        /**
         * Its origin's file disallows it, or could not be read, and the override takes it.
         */
        OVERRIDDEN,
        /**
         * Its origin's file disallows it.
         */
        DISALLOWED
    }

    private final Map<String, RobotsTxt> files = new LinkedHashMap<>();
    private final List<String> overrides;

    /**
     * Rules without a file yet.
     *
     * @param overrides the prefixes of the override, canonical
     */
    public RobotsRules(List<String> overrides) {
        this.overrides = List.copyOf(overrides);
    }

    /**
     * Whether the override bypasses an origin's file: a prefix of it is the origin's root.
     *
     * @param origin the origin, as {@link CanonicalUrl#origin} gives it
     * @return {@code true} when it does
     */
    public boolean bypasses(String origin) {
        return overrides.contains(origin + "/");
    }

    /**
     * Adds the file of an origin.
     *
     * @param origin the origin
     * @param file   what its {@code robots.txt} says
     */
    public void add(String origin, RobotsTxt file) {
        files.put(origin, file);
    }

    /**
     * The file of an origin.
     *
     * @param origin the origin
     * @return the file, or {@code null} when none was added
     */
    public RobotsTxt file(String origin) {
        return files.get(origin);
    }

    /**
     * Whether a prefix of the override takes a URL: on it, a page's {@code noindex} and {@code nofollow} do not hold,
     * nor a link's {@code rel="nofollow"}.
     *
     * @param canonical the canonical URL
     * @return {@code true} when one does
     */
    public boolean overrides(String canonical) {
        return overrides.stream().anyMatch(canonical::startsWith);
    }

    /**
     * What the rules say of a URL. A URL of an origin without a file is disallowed.
     *
     * @param canonical the canonical URL
     * @return the verdict
     */
    public Verdict check(String canonical) {
        String origin = CanonicalUrl.origin(canonical);
        RobotsTxt file = files.get(origin);
        if (file != null && file.allows(canonical.substring(origin.length()))) {
            return Verdict.ALLOWED;
        }
        if (file != null && overrides.stream().anyMatch(canonical::startsWith)) {
            return Verdict.OVERRIDDEN;
        }
        return Verdict.DISALLOWED;
    }

    /**
     * Whether the operator lists a host for the override: one of the patterns is the host, or is {@code *.} and a
     * domain the host is under ({@code *.example.no} takes {@code www.example.no}, not {@code example.no}).
     *
     * @param host     the host, in lower case
     * @param patterns the operator's patterns ({@code data.collector.crawl.robots-override-hosts})
     * @return {@code true} when one takes it
     */
    public static boolean permitted(String host, List<String> patterns) {
        String name = host.toLowerCase(Locale.ROOT);
        for (String written : patterns) {
            String pattern = written.strip().toLowerCase(Locale.ROOT);
            if (pattern.startsWith("*.") ? name.endsWith(pattern.substring(1)) && name.length() > pattern.length() - 1
                    : name.equals(pattern)) {
                return true;
            }
        }
        return false;
    }
}
