package io.descoped.dc.api.plan;

import io.descoped.dc.api.model.Limits;
import io.descoped.dc.api.model.LimitsFor;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Source;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The checks of {@link ModelChecks} on the limits of the source: each block of limits says what it says once, and
 * consistently (a start under its cap, no status both busy and blocked, no status of success, none dc reads itself
 * (401, 404 and 410) and none it reads as busy already); and each {@code limits for} block names, when its origin is
 * written in full, an origin, another host than the source's and than every other block's (by host, as the limiter
 * keys its gates). Whether a run reaches the host of a block is not decided here: a redirect dc follows may lead to a
 * host the text writes nowhere. The findings are about the specification: no address, and the field
 * {@code source.limits} or {@code source.limitsFor[i]}.
 */
final class LimitChecks {

    private static final Set<Integer> BUILT_IN_BUSY = Set.of(429, 503);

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
            origin(limits.origin(), i, field, what, own, hosts, findings);
        }
    }

    // the origin of a limits for block, when it is written in full: an origin, another host than the source's, and
    // than every block's before it
    private static void origin(Value value, int i, String field, String what, Origin own,
                               Map<String, Integer> hosts, CheckFindings findings) {
        String text = written(value);
        if (text == null) {
            return;
        }
        if (!Origin.isOrigin(text)) {
            findings.error(ModelCheckCodes.LIMITS_NOT_AN_ORIGIN, null, field, what + " is for what is not an"
                    + " origin: an origin is http:// or https://, a host and an optional port, with no path, query"
                    + " or fragment");
            return;
        }
        Origin origin = Origin.of(text);
        if (own != null && own.host().equals(origin.host())) {
            findings.error(ModelCheckCodes.LIMITS_OWN_HOST, null, field, what + " is for the host of the"
                    + " source's URL, whose limits are the source's own limits block");
            return;
        }
        Integer before = hosts.putIfAbsent(origin.host(), i);
        if (before != null) {
            findings.error(ModelCheckCodes.LIMITS_DUPLICATE_HOST, null, field, what + " is for the host of the"
                    + " limits for block " + (before + 1) + ": a host has one block of limits");
        }
    }

    // what one block says, checked on its own
    private static void block(Limits limits, String field, String what, CheckFindings findings) {
        if (limits.startWith() != null && limits.atOnce() != null && limits.startWith() > limits.atOnce()) {
            findings.error(ModelCheckCodes.LIMITS_START_ABOVE_CAP, null, field, what + " starts with "
                    + limits.startWith() + " at once, above its at most " + limits.atOnce() + " at once, which the"
                    + " limiter never passes");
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
                        + status + " as busy or blocked: an answer 2xx or 3xx is never a source's word on dc");
            } else if (status == 401) {
                findings.error(ModelCheckCodes.LIMITS_RESERVED_STATUS, null, field, what + " reads the status 401"
                        + " as busy or blocked: a 401 is a login's to decide, which renews the login on it, and a 401"
                        + " after the renewal is a refusal");
            } else if (RESERVED.contains(status)) {
                findings.error(ModelCheckCodes.LIMITS_RESERVED_STATUS, null, field, what + " reads the status "
                        + status + " as busy or blocked: dc reads it as an answer, since what is asked for is not"
                        + " there");
            }
        }
        for (Integer status : limits.busyWhen()) {
            if (BUILT_IN_BUSY.contains(status)) {
                findings.error(ModelCheckCodes.LIMITS_BUILT_IN_BUSY, null, field, what + " has " + status + " in busy"
                        + " when, which dc reads as busy already, as it does 429 and 503");
            }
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
