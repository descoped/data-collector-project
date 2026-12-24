package io.descoped.dc.core.limits;

import io.descoped.dc.api.model.api.Cost;
import io.descoped.dc.api.model.api.Limits;
import io.descoped.dc.api.model.api.Rate;
import io.descoped.dc.api.model.api.UnitBudget;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * What one run's text says of one host (its {@code limits} or {@code limits for} block): the caps the limiter never
 * passes, where it starts the host when it has no state for it yet, how the host speaks, its budgets of units and what
 * an attempt costs of them.
 *
 * @param caps      the caps the text declares
 * @param startWith the limit at once the host starts at ({@code start with n at once}), or {@code null} for dc's
 *                  start: the cap at once the text declares, or else the run's places
 * @param signals   how the host says it is busy or has blocked dc
 * @param budgets   the budgets of the host ({@code budget n per window}), in the order written
 * @param costs     what an attempt to the host costs ({@code cost n ...}), in the order written
 */
public record HostRules(Caps caps, Integer startWith, Signals signals, List<UnitBudget> budgets, List<Cost> costs) {

    /**
     * Nothing said of the host.
     */
    public static final HostRules NONE = new HostRules(Caps.NONE, null, Signals.NONE);

    /**
     * Checks the rules.
     *
     * @param caps      the caps
     * @param startWith the start, or {@code null}
     * @param signals   the signals
     * @param budgets   the budgets
     * @param costs     the costs
     * @throws NullPointerException     when a part but the start is {@code null}
     * @throws IllegalArgumentException when the start is under 1
     */
    public HostRules {
        Objects.requireNonNull(caps, "caps");
        Objects.requireNonNull(signals, "signals");
        budgets = List.copyOf(budgets);
        costs = List.copyOf(costs);
        if (startWith != null && startWith < 1) {
            throw new IllegalArgumentException("A host's initial concurrency limit is at least 1, not " + startWith);
        }
    }

    /**
     * Rules without a budget.
     *
     * @param caps      the caps
     * @param startWith the start, or {@code null}
     * @param signals   the signals
     */
    public HostRules(Caps caps, Integer startWith, Signals signals) {
        this(caps, startWith, signals, List.of(), List.of());
    }

    /**
     * A block of limits of a text as the rules of its host: its caps, its start, its signals, its budgets and its
     * costs.
     *
     * @param limits the block
     * @return the rules
     */
    public static HostRules of(Limits limits) {
        Rate rate = limits.rate();
        Duration spacing = rate == null ? null
                : Duration.ofNanos(rate.per().getDuration().toNanos() / rate.requests());
        Signals signals = new Signals(Set.copyOf(limits.busyWhen()), Set.copyOf(limits.blockedWhen()),
                limits.blockedUnder() == null ? 0 : limits.blockedUnder() * 1024L);
        return new HostRules(new Caps(limits.atOnce(), spacing, null, null), limits.startWith(), signals,
                limits.budgets(), limits.costs());
    }

    /**
     * These rules with other caps, as a crawl's {@code crawl-delay} gives.
     *
     * @param other the caps
     * @return the rules
     */
    public HostRules withCaps(Caps other) {
        return new HostRules(other, startWith, signals, budgets, costs);
    }

    /**
     * Where a gate made for the host starts: the start the text says, at most its cap at once; else its cap at once;
     * else the run's places.
     *
     * @param places the run's places
     * @return the limit at once to start at
     */
    public int start(int places) {
        if (startWith != null) {
            return caps.atOnce() == null ? startWith : Math.min(startWith, caps.atOnce());
        }
        return caps.atOnce() != null ? caps.atOnce() : Math.max(1, places);
    }

    /**
     * The cost line that holds for an attempt: the first, in the order written, whose method (any without one) and
     * path match. The query of the URL is never matched.
     *
     * @param method the method of the attempt, in any case
     * @param url    its URL
     * @return the line, or {@code null} when none holds: the attempt costs 1
     */
    public Cost cost(String method, String url) {
        if (costs.isEmpty()) {
            return null;
        }
        String path = path(url);
        for (Cost cost : costs) {
            if (cost.method() != null && !cost.method().equalsIgnoreCase(method)) {
                continue;
            }
            if (cost.path() == null || matches(cost.path(), path)) {
                return cost;
            }
        }
        return null;
    }

    // the raw path of a URL, / when it has none
    private static String path(String url) {
        try {
            String path = URI.create(url).getRawPath();
            return path == null || path.isEmpty() ? "/" : path;
        } catch (IllegalArgumentException _) {
            return "/";
        }
    }

    /**
     * Whether a path matches the path of a cost line: {@code *} is any characters within one segment, {@code **} at
     * its end the rest of the path, and every other character is itself.
     *
     * @param pattern the path of the line
     * @param path    the path of the attempt
     * @return {@code true} when it matches
     */
    static boolean matches(String pattern, String path) {
        if (pattern.endsWith("**")) {
            return match(pattern.substring(0, pattern.length() - 2), 0, path, 0, true);
        }
        return match(pattern, 0, path, 0, false);
    }

    // whether a path from a place matches a pattern of literal characters and single stars from a place: the whole
    // path, or a start of it when the rest may follow
    private static boolean match(String pattern, int p, String path, int at, boolean rest) {
        if (p == pattern.length()) {
            return at == path.length() || rest;
        }
        char c = pattern.charAt(p);
        if (c == '*') {
            // any characters within one segment: none, or one that is not a slash and then the same
            for (int end = at; ; end++) {
                if (match(pattern, p + 1, path, end, rest)) {
                    return true;
                }
                if (end == path.length() || path.charAt(end) == '/') {
                    return false;
                }
            }
        }
        return at < path.length() && path.charAt(at) == c && match(pattern, p + 1, path, at + 1, rest);
    }
}
