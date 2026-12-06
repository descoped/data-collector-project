package io.descoped.dc.api.plan;

import io.descoped.dc.api.http.Origin;
import io.descoped.dc.api.model.Feed;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Limits;
import io.descoped.dc.api.model.LimitsFor;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.LoginRequest;
import io.descoped.dc.api.model.RequestLogin;
import io.descoped.dc.api.model.Request;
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
 * written in full, an origin, another host than the source's and than every other block's, and one a run reaches as far
 * as the text says: the host of the source, of an origin a login lists, or of a URL the text writes (by host, as the
 * limiter keys its gates). When the origin of a URL is not known from its text (it reads a value before its path),
 * whether an origin is reached is not decided here. The findings are about the specification: no address, and the field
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
        Set<String> reached = reached(model, own);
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
                findings.error(ModelCheckCodes.LIMITS_NOT_AN_ORIGIN, null, field, what + " is for what is not an"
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
                        + " limits for block " + (before + 1) + ": a host has one block of limits");
                continue;
            }
            if (reached != null && !reached.contains(origin.host())) {
                findings.error(ModelCheckCodes.LIMITS_UNREACHED_ORIGIN, null, field, what + " is for a host no"
                        + " request of the specification goes to: neither the source's, nor that of an origin a login"
                        + " lists, nor that of a URL it writes");
            }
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

    // the hosts a run of the model reaches, as far as its text says, or null when the origin of one of its URLs (or
    // of one a login lists) is not known from its text; by host, as the limiter keys its gates: a scheme or a port
    // does not make another host
    private static Set<String> reached(Specification model, Origin source) {
        Set<String> reached = new HashSet<>();
        List<Value> urls = new ArrayList<>();
        if (model.source() != null) {
            urls.add(model.source().url());
        }
        for (Function function : model.functions().values()) {
            switch (function) {
                case Request request -> urls.add(request.url());
                case Feed feed -> {
                    urls.add(feed.url());
                    if (feed.start().isRequest()) {
                        urls.add(feed.start().url());
                    }
                }
            }
        }
        for (Login login : model.logins()) {
            if (!(login instanceof RequestLogin requests)) {
                // the token endpoint of an oauth login is in its issuer's metadata, not in the text
                return null;
            }
            requests.requests().stream().map(LoginRequest::url).forEach(urls::add);
            for (Value origin : login.origins()) {
                String text = written(origin);
                if (text == null || !Origin.isOrigin(text)) {
                    return null;
                }
                reached.add(Origin.of(text).host());
            }
        }
        for (Value url : urls) {
            Origin origin = HostBinding.target(url, source);
            if (origin == null) {
                return null;
            }
            reached.add(origin.host());
        }
        return reached;
    }
}
