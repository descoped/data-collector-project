package io.descoped.dc.api.plan;

import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Cost;
import io.descoped.dc.api.model.api.HeaderRead;
import io.descoped.dc.api.model.api.Limits;
import io.descoped.dc.api.model.api.LimitsFor;
import io.descoped.dc.api.model.api.Source;
import io.descoped.dc.api.model.api.UnitBudget;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The checks of {@link ModelChecks} on the limits of the source: each block of limits says what it says once, and
 * consistently (a start under its cap, no status both busy and blocked, no status of success, none dc reads itself
 * (401, 404 and 410) and none it reads as busy already; each budget's window whole minutes from 1m to 24h, a fixed
 * one dividing a day, one budget per window; a cost line under a budget, not above the smallest, its path a path; no
 * header that carries credentials read for units); and each {@code limits for} block names, when its origin is
 * written in full, an origin, another host than the source's and than every other block's (by host, as the limiter
 * keys its gates). Whether a run reaches the host of a block is not decided here: a redirect dc follows may lead to a
 * host the text writes nowhere. The findings are about the specification: no address, and the field
 * {@code source.limits} or {@code source.limitsFor[i]}, or a field below one: {@code .budgets[j]} or {@code .costs[j]}.
 */
final class LimitChecks {

    private static final Set<Integer> BUILT_IN_BUSY = Set.of(429, 503);

    private static final Duration SHORTEST_WINDOW = Duration.ofMinutes(1);

    private static final Duration LONGEST_WINDOW = Duration.ofDays(1);

    // the headers that carry credentials, in lower case, which a budget or a cost never reads
    private static final Set<String> CREDENTIAL_HEADERS = Set.of("authorization", "proxy-authorization", "cookie",
            "set-cookie", "www-authenticate", "proxy-authenticate");

    // the statuses dc reads itself, which no text may claim as busy or blocked
    private static final Set<Integer> RESERVED = Set.of(401, 404, 410);

    private LimitChecks() {
    }

    /**
     * Checks the limits of a model's source.
     *
     * @param model    the model
     * @param findings where the findings go
     */
    static void check(Specification model, CheckFindings findings) {
        Source source = model.source();
        if (source == null) {
            return;
        }
        if (source.limits() != null) {
            block(source.limits(), "source.limits", "The limits block of the source", findings);
        }
        Origin own = source.url() instanceof Template template && !template.hasPlaceholders()
                ? Origin.of(template.text()) : null;
        Map<String, Integer> hosts = new HashMap<>();
        for (int i = 0; i < source.limitsFor().size(); i++) {
            LimitsFor limits = source.limitsFor().get(i);
            String field = "source.limitsFor[" + i + "]";
            String what = "The limits for block " + (i + 1) + " of the source";
            block(limits.limits(), field, what, findings);
            String text = written(limits.origin());
            if (text == null) {
                continue;
            }
            if (!Origin.isOrigin(text)) {
                findings.error(ModelCheckCodes.LIMITS_NOT_AN_ORIGIN, null, field, what + " names a value that is not an"
                        + " origin: an origin is http:// or https://, a host and an optional port, with no path, query"
                        + " or fragment");
                continue;
            }
            Origin origin = Origin.of(text);
            if (own != null && own.host().equals(origin.host())) {
                findings.error(ModelCheckCodes.LIMITS_OWN_HOST, null, field, what + " is for the host of the"
                        + " source's URL, whose limits are the source's own limits block");
                continue;
            }
            Integer before = hosts.putIfAbsent(origin.host(), i);
            if (before != null) {
                findings.error(ModelCheckCodes.LIMITS_DUPLICATE_HOST, null, field, what + " is for the host of the"
                        + " limits for block " + (before + 1) + ": a host has one limits block");
            }
        }
    }

    // what one block says, checked on its own
    private static void block(Limits limits, String field, String what, CheckFindings findings) {
        if (limits.startWith() != null && limits.atOnce() != null && limits.startWith() > limits.atOnce()) {
            findings.error(ModelCheckCodes.LIMITS_START_ABOVE_CAP, null, field, what + " starts with "
                    + limits.startWith() + " at once, above its at most " + limits.atOnce() + " at once, which the"
                    + " limiter never exceeds");
        }
        Set<Integer> busy = new HashSet<>(limits.busyWhen());
        for (Integer status : limits.blockedWhen()) {
            if (busy.contains(status)) {
                findings.error(ModelCheckCodes.LIMITS_BUSY_AND_BLOCKED, null, field, what + " has the status "
                        + status + " both in busy when and in blocked when");
            }
        }
        List<Integer> signals = new ArrayList<>(limits.busyWhen());
        signals.addAll(limits.blockedWhen());
        for (Integer status : signals) {
            if (status >= 200 && status < 400) {
                findings.error(ModelCheckCodes.LIMITS_SUCCESS_STATUS, null, field, what + " reads the status "
                        + status + " as busy or blocked: a 2xx or 3xx response is never a busy or block signal");
            } else if (status == 401) {
                findings.error(ModelCheckCodes.LIMITS_RESERVED_STATUS, null, field, what + " reads the status 401"
                        + " as busy or blocked: a 401 is handled by the login, which renews on it, and a 401"
                        + " after the renewal is a refusal");
            } else if (RESERVED.contains(status)) {
                findings.error(ModelCheckCodes.LIMITS_RESERVED_STATUS, null, field, what + " reads the status "
                        + status + " as busy or blocked: dc treats it as a normal response, since the requested"
                        + " resource is not there");
            }
        }
        for (Integer status : limits.busyWhen()) {
            if (BUILT_IN_BUSY.contains(status)) {
                findings.error(ModelCheckCodes.LIMITS_BUILT_IN_BUSY, null, field, what + " has " + status + " in busy"
                        + " when, which dc already treats as busy, as it does 429 and 503");
            }
        }
        budgets(limits, field, what, findings);
        costs(limits, field, what, findings);
    }

    // the budgets of a block: each window whole minutes within a day, a fixed one dividing the day, one per window
    private static void budgets(Limits limits, String field, String what, CheckFindings findings) {
        Map<Duration, Integer> windows = new HashMap<>();
        for (int i = 0; i < limits.budgets().size(); i++) {
            UnitBudget budget = limits.budgets().get(i);
            String at = field + ".budgets[" + i + "]";
            String which = what + ", in its budget " + (i + 1) + ",";
            Duration window = budget.window();
            if (window.compareTo(SHORTEST_WINDOW) < 0 || window.compareTo(LONGEST_WINDOW) > 0
                    || window.toSeconds() % 60 != 0 || window.toNanosPart() != 0) {
                findings.error(ModelCheckCodes.LIMITS_BUDGET_WINDOW, null, at, which + " has a window that is not"
                        + " whole minutes from 1m to 24h");
            } else if (budget.fixed() && LONGEST_WINDOW.toSeconds() % window.toSeconds() != 0) {
                findings.error(ModelCheckCodes.LIMITS_BUDGET_WINDOW, null, at, which + " is fixed with a window that"
                        + " does not divide a day, so its windows could not start at multiples of it from midnight");
            }
            Integer before = windows.putIfAbsent(window, i);
            if (before != null) {
                findings.error(ModelCheckCodes.LIMITS_DUPLICATE_BUDGET, null, at, which + " has the window of its"
                        + " budget " + (before + 1) + ": a window has one budget");
            }
            secretHeader(budget.left(), at, which, findings);
            if (budget.renews() != null) {
                secretHeader(budget.renews().from(), at, which, findings);
            }
        }
    }

    // the cost lines of a block: under a budget, under the smallest of them, each path a path
    private static void costs(Limits limits, String field, String what, CheckFindings findings) {
        int smallest = limits.budgets().stream().mapToInt(UnitBudget::units).min().orElse(Integer.MAX_VALUE);
        for (int i = 0; i < limits.costs().size(); i++) {
            Cost cost = limits.costs().get(i);
            String at = field + ".costs[" + i + "]";
            String which = what + ", in its cost line " + (i + 1) + ",";
            if (limits.budgets().isEmpty()) {
                findings.error(ModelCheckCodes.LIMITS_COST_WITHOUT_BUDGET, null, at, which + " declares a cost with no"
                        + " budget to charge it to, which does nothing");
            } else if (cost.units() > smallest) {
                findings.error(ModelCheckCodes.LIMITS_COST_ABOVE_BUDGET, null, at, which + " costs " + cost.units()
                        + " units, above the " + smallest + " of the smallest budget: such a request could never"
                        + " start");
            }
            if (cost.path() != null && !isPath(cost.path())) {
                findings.error(ModelCheckCodes.LIMITS_COST_PATH, null, at, which + " names a value that is not a path:"
                        + " a path starts with /, has no ? and has ** only at its end");
            }
            if (cost.reading() instanceof Cost.Told(Cost.HeaderNumber(String header))) {
                secretHeader(HeaderRead.of(header), at, which, findings);
            }
        }
    }

    // a path of a cost line: led by a slash, no query, ** only at its end
    private static boolean isPath(String path) {
        int rest = path.indexOf("**");
        return path.startsWith("/") && path.indexOf('?') < 0 && path.indexOf('#') < 0
                && (rest < 0 || rest == path.length() - 2);
    }

    // a header a budget or a cost reads must not be one that carries credentials
    private static void secretHeader(HeaderRead read, String at, String which, CheckFindings findings) {
        if (read != null && CREDENTIAL_HEADERS.contains(read.header().toLowerCase(Locale.ROOT))) {
            findings.error(ModelCheckCodes.LIMITS_SECRET_HEADER, null, at, which + " reads the header "
                    + read.header() + ", which carries credentials, never a number of units");
        }
    }

    // the text of an origin written in full, or null when it reads a value
    private static String written(Value value) {
        return switch (value) {
            case Template template when !template.hasPlaceholders() -> template.text();
            case Literal literal -> literal.text();
            default -> null;
        };
    }
}
