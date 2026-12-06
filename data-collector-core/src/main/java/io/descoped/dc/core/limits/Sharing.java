package io.descoped.dc.core.limits;

import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * How an instance shares the budgets of its hosts with the other instances of dc on a shared store of host state:
 * the egress it sends from, which makes the budget key with the host's name, and how often it renews its leases.
 *
 * @param egress the name of the address or network this instance sends from ({@code data.collector.limits.egress}),
 *               in lower case, or empty for the one egress of every instance that shares the store
 * @param lease  how often it renews its lease on each host's budget ({@code data.collector.limits.lease}); a lease
 *               expires three of these after it was renewed
 */
public record Sharing(String egress, Duration lease) {

    /**
     * The longest lease period.
     */
    static final Duration LONGEST = Duration.ofHours(1);

    private static final Pattern EGRESS = Pattern.compile("[a-z0-9][a-z0-9._:/-]{0,99}");

    /**
     * dc's sharing: one egress, a lease renewed every ten seconds.
     */
    static final Sharing STANDARD = new Sharing("", Duration.ofSeconds(10));

    /**
     * Checks the sharing.
     *
     * @throws NullPointerException     when a part is {@code null}
     * @throws IllegalArgumentException when the egress is not a name of letters, digits and {@code . _ : / -} (an
     *                                  address, a network, a name of the operator's), or the lease is not from a
     *                                  millisecond to an hour; the message names the key
     */
    public Sharing {
        Objects.requireNonNull(egress, "egress");
        Objects.requireNonNull(lease, "lease");
        egress = egress.strip().toLowerCase(Locale.ROOT);
        if (!egress.isEmpty() && !EGRESS.matcher(egress).matches()) {
            throw new IllegalArgumentException("data.collector.limits.egress is not a name of up to 100 letters,"
                    + " digits and . _ : / -");
        }
        if (lease.compareTo(Duration.ofMillis(1)) < 0 || lease.compareTo(LONGEST) > 0) {
            throw new IllegalArgumentException("data.collector.limits.lease is not from PT0.001S to PT1H");
        }
    }

    /**
     * The budget key of a host: its name, and {@code @} and the egress when there is one. Never a URL.
     *
     * @param host the host, in lower case
     * @return the key
     */
    String key(String host) {
        return egress.isEmpty() ? host : host + "@" + egress;
    }

    /**
     * The host of a budget key of this egress.
     *
     * @param key the key
     * @return the host, or {@code null} when the key is of another egress
     */
    String host(String key) {
        int at = key.lastIndexOf('@');
        if (egress.isEmpty()) {
            return at < 0 ? key : null;
        }
        return at > 0 && key.substring(at + 1).equals(egress) ? key.substring(0, at) : null;
    }
}
