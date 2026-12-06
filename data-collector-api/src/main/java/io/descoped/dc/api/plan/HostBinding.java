package io.descoped.dc.api.plan;

import io.descoped.dc.api.http.Origin;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Signer;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The checks of {@link ModelChecks} on where the credentials of a request may go, as far as the text of its URL says:
 * a request that names a login goes to the origin of the source's URL or to an origin the login lists ({@code for});
 * a request signed by a signer of its own goes to the origin of the source's URL, which the specification must have;
 * and each origin a login lists that is written in full is an origin and nothing more. A URL that starts with
 * {@code /} goes to the source. The origin of any other URL is known when its text names it before the first
 * <code>${</code>: a scheme, a host and a port, then a {@code /}, a {@code ?} or a {@code #}, or the end of a text
 * without a placeholder. When the origin of a URL, of the source or of one the login lists is not known, the run
 * holds the rule as it sends the request. A request of a login goes where its URL says, with its own lines alone, and
 * is checked only for the login it uses, if any.
 */
final class HostBinding {

    private static final String SIGNER = "signer";

    // the origin of the source's URL; null when the specification has none or its URL reads a value
    private final Origin source;
    // whether the origin of the source is known: it has none, or its URL is written in full
    private final boolean sourceKnown;
    private final boolean hasSource;
    // the origins each login lists, by its id; null for a login one of whose origins reads a value
    private final Map<String, List<Origin>> logins = new HashMap<>();
    private final CheckFindings findings;

    HostBinding(Specification model, CheckFindings findings) {
        this.findings = findings;
        this.hasSource = model.source() != null;
        if (model.source() == null) {
            source = null;
            sourceKnown = true;
        } else if (model.source().url() instanceof Template template && !template.hasPlaceholders()) {
            source = Origin.of(template.text());
            sourceKnown = source != null;
        } else {
            source = null;
            sourceKnown = false;
        }
        for (Login login : model.logins()) {
            logins.put(login.id(), origins(login));
        }
    }

    // the origins a login lists, each written in full and checked; null when one reads a value
    private List<Origin> origins(Login login) {
        List<Origin> origins = new ArrayList<>();
        boolean known = true;
        for (int i = 0; i < login.origins().size(); i++) {
            Value value = login.origins().get(i);
            String text = switch (value) {
                case Template template when !template.hasPlaceholders() -> template.text();
                case Literal literal -> literal.text();
                default -> null;
            };
            if (text == null) {
                known = false;
            } else if (Origin.isOrigin(text)) {
                origins.add(Origin.of(text));
            } else {
                known = false;
                findings.error(ModelCheckCodes.NOT_AN_ORIGIN, StepAddress.login(login.id()).part("origins").index(i),
                        null, "The login " + login.id() + " lists, with for, what is not an origin: an origin is"
                                + " http:// or https://, a host and an optional port, with no path, query or"
                                + " fragment");
            }
        }
        return known ? origins : null;
    }

    /**
     * Checks where a request's credentials go.
     *
     * @param at     the address of the request
     * @param field  the field of its URL
     * @param url    its URL
     * @param login  the id of its login, or {@code null}
     * @param signer its own signer, or {@code null}
     * @param what   what the request is, for a message ("the request page")
     */
    void check(StepAddress at, String field, Value url, String login, Signer signer, String what) {
        if (signer != null && !hasSource) {
            findings.error(ModelCheckCodes.NO_SOURCE, at, SIGNER, "The signer " + signer.provider() + "."
                    + signer.name() + " of " + what + " signs for the origin of the source's URL, and the"
                    + " specification has no source");
        }
        Origin target = target(url, source);
        if (target == null || !sourceKnown) {
            return;
        }
        boolean toSource = target.equals(source);
        if (login != null && !toSource && logins.containsKey(login)) {
            List<Origin> listed = logins.get(login);
            if (listed != null && !listed.contains(target)) {
                findings.error(ModelCheckCodes.NOT_FOR_HOST, at, field, "The login " + login + " is not for the"
                        + " host of " + what + ": a login's headers go to the origin of the source's URL and to the"
                        + " origins it lists with for, and this URL goes to another");
            }
        }
        if (signer != null && hasSource && !toSource) {
            findings.error(ModelCheckCodes.NOT_FOR_HOST, at, field, "The signer " + signer.provider() + "."
                    + signer.name() + " of " + what + " is for the origin of the source's URL, and this URL goes to"
                    + " another");
        }
    }

    // the origin a URL goes to, as far as its text says: the source's for one that starts with '/', the one its text
    // names before its first placeholder, or null when it is not known
    static Origin target(Value url, Origin source) {
        if (!(url instanceof Template(var text))) {
            return null;
        }
        if (text.startsWith("/")) {
            return source;
        }
        int placeholder = text.indexOf("${");
        if (placeholder < 0) {
            return Origin.of(text);
        }
        String known = text.substring(0, placeholder);
        int authority = known.indexOf("://");
        if (authority < 0) {
            return null;
        }
        for (int i = authority + "://".length(); i < known.length(); i++) {
            char c = known.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                return Origin.of(known.substring(0, i));
            }
        }
        return null;
    }
}
