package io.descoped.dc.core.http;

import io.descoped.dc.api.error.ExecutionException;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The guard against addresses dc must not reach: after name resolution, a URL whose host is a loopback, link-local,
 * private ({@code 10.0.0.0/8}, {@code 172.16.0.0/12}, {@code 192.168.0.0/16}, {@code fc00::/7}), shared
 * ({@code 100.64.0.0/10}), unspecified ({@code 0.0.0.0/8}, {@code ::}), multicast or broadcast address, or a cloud's
 * metadata address ({@code 169.254.169.254}, {@code fd00:ec2::254}, {@code 100.100.100.200}, and
 * {@code metadata.google.internal} by its name), is refused before anything is sent to it. An IPv4 address inside an
 * IPv6 one (mapped, or the NAT64 prefix {@code 64:ff9b::/96}) is read as the IPv4 address.
 * <p>
 * It holds for every URL whose host dc did not take from the text ({@link #check(String, boolean)} with
 * {@code named} false): a host a value, a setting or a call fills in, on every hop, and a redirect to a host the text
 * does not write. A host the text writes is the author's choice and passes, except a metadata address, which is always
 * refused. A host every address of which the operator allows ({@value #ALLOWED_KEY}: CIDRs, single addresses and host
 * names, separated by commas or spaces, empty by default) passes: so a deployment reaches its own private services
 * through a link or a redirect.
 * <p>
 * An origin the host mapping ({@code data.collector.http.hostMapping}) sends elsewhere passes: dc never connects to
 * the addresses of its name, and where it goes is the operator's choice.
 * <p>
 * A host the text names that a fetcher of a plug-in fetches, which dc does not connect to, is checked by its name and
 * an address literal only ({@link #checkName}), with no name resolved.
 * <p>
 * The check is made on the addresses the resolver gives just before the request is sent. The JDK's client resolves
 * the name again when it connects, and cannot be given the address checked, so a name whose answer changes between
 * the two (DNS rebinding) is a risk this guard does not remove. A refusal names the origin and the kind of address,
 * never the address.
 */
public final class AddressGuard {

    /**
     * The configuration key of the operator's allow list.
     */
    public static final String ALLOWED_KEY = "data.collector.http.allowed-addresses";

    /**
     * The code of a refused address, at the start of the message.
     */
    public static final String REFUSED = "address.refused";

    /**
     * The code of a host whose name cannot be resolved, at the start of the message.
     */
    public static final String UNRESOLVED = "address.unresolved";

    private static final String METADATA_NAME = "metadata.google.internal";
    private static final List<InetAddress> METADATA = List.of(
            InetAddress.ofLiteral("169.254.169.254"),
            InetAddress.ofLiteral("fd00:ec2::254"),
            InetAddress.ofLiteral("100.100.100.200"));
    private static final Block PRIVATE_10 = Block.of("10.0.0.0/8");
    private static final Block PRIVATE_172 = Block.of("172.16.0.0/12");
    private static final Block PRIVATE_192 = Block.of("192.168.0.0/16");
    private static final Block UNIQUE_LOCAL = Block.of("fc00::/7");
    private static final Block SHARED = Block.of("100.64.0.0/10");
    private static final Block THIS_NETWORK = Block.of("0.0.0.0/8");
    private static final Block NAT64 = Block.of("64:ff9b::/96");
    private static final InetAddress BROADCAST = InetAddress.ofLiteral("255.255.255.255");

    private final Resolver resolver;
    private final List<Block> allowed;
    private final Set<String> allowedNames;
    private final Set<String> mapped;

    /**
     * What gives the addresses of a host name: the system's, as the JDK's client resolves it, or a test's.
     */
    @FunctionalInterface
    public interface Resolver {

        /**
         * The system's resolver, {@link InetAddress#getAllByName(String)}.
         */
        Resolver SYSTEM = host -> List.of(InetAddress.getAllByName(host));

        /**
         * The addresses of a host name.
         *
         * @param host the name, never an address literal
         * @return its addresses
         * @throws UnknownHostException when it has none
         */
        List<InetAddress> resolve(String host) throws UnknownHostException;
    }

    /**
     * The refusal of a URL whose address dc must not reach.
     */
    public static final class AddressRefusedException extends ExecutionException {

        @java.io.Serial
        private static final long serialVersionUID = 1L;

        AddressRefusedException(String message) {
            super(message);
        }
    }

    private AddressGuard(Resolver resolver, List<Block> allowed, Set<String> allowedNames, Set<String> mapped) {
        this.resolver = resolver;
        this.allowed = allowed;
        this.allowedNames = allowedNames;
        this.mapped = mapped;
    }

    /**
     * The guard a configuration gives: its allow list ({@value #ALLOWED_KEY}) and the origins its host mapping sends
     * elsewhere.
     *
     * @param configuration the configuration
     * @param resolver      what resolves a host name
     * @return the guard
     * @throws IllegalArgumentException when an entry of the allow list is not a CIDR, an address or a host name; the
     *                                  message names the key and the entry's number, never its value
     */
    public static AddressGuard of(Map<String, String> configuration, Resolver resolver) {
        Objects.requireNonNull(resolver, "resolver");
        List<Block> allowed = new ArrayList<>();
        Set<String> names = new LinkedHashSet<>();
        String list = configuration.get(ALLOWED_KEY);
        if (list != null && !list.isBlank()) {
            String[] entries = list.strip().split("[,\\s]+");
            for (int i = 0; i < entries.length; i++) {
                String entry = entries[i].strip();
                if (entry.isEmpty()) {
                    continue;
                }
                try {
                    if (entry.contains("/") || isLiteral(entry)) {
                        allowed.add(Block.of(entry.contains("/") ? entry : entry + "/" + width(entry)));
                    } else if (entry.matches("[A-Za-z0-9.-]+")) {
                        names.add(name(entry));
                    } else {
                        throw new IllegalArgumentException();
                    }
                } catch (IllegalArgumentException _) {
                    throw new IllegalArgumentException(ALLOWED_KEY + ": entry " + (i + 1) + " is not a CIDR, an"
                            + " address or a host name");
                }
            }
        }
        Set<String> mapped = HostMappingClient.parse(configuration.get(HostMappingClient.SETTING)).keySet();
        return new AddressGuard(resolver, List.copyOf(allowed), Set.copyOf(names), Set.copyOf(mapped));
    }

    /**
     * Checks the host of a URL before a request is sent to it.
     *
     * @param url   the URL
     * @param named whether the text names its host: then only a metadata address is refused, and a name that cannot
     *              be resolved is left to the client
     * @throws AddressRefusedException when an address of its host is one dc must not reach ({@value #REFUSED}), or
     *                                 the host of a URL the text does not name cannot be resolved
     *                                 ({@value #UNRESOLVED}); the message names the origin, never an address
     */
    public void check(String url, boolean named) {
        check(url, named, true);
    }

    /**
     * Checks the host of a URL the text names, which dc does not connect to itself (a fetcher of a plug-in does): its
     * name and an address literal, with no name resolved, for a metadata address.
     *
     * @param url the URL
     * @throws AddressRefusedException when its host is a metadata address by its name or literal ({@value #REFUSED})
     */
    public void checkName(String url) {
        check(url, true, false);
    }

    private void check(String url, boolean named, boolean resolve) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException _) {
            return;
        }
        String host = uri.getHost();
        if (host == null || uri.getScheme() == null || mapped.contains(HostMappingClient.origin(uri))) {
            return;
        }
        String name = name(host);
        if (allowedNames.contains(name)) {
            return;
        }
        String origin = HostMappingClient.origin(uri);
        if (METADATA_NAME.equals(name)) {
            throw refused(origin, "a cloud's metadata service");
        }
        List<InetAddress> addresses;
        if (isLiteral(name)) {
            try {
                addresses = List.of(InetAddress.ofLiteral(name));
            } catch (IllegalArgumentException _) {
                throw refused(origin, "an address dc cannot read");
            }
        } else if (!resolve) {
            return;
        } else {
            try {
                addresses = resolver.resolve(name);
            } catch (UnknownHostException | RuntimeException _) {
                addresses = List.of();
            }
            if (addresses.isEmpty()) {
                if (named) {
                    return;
                }
                throw new AddressRefusedException(UNRESOLVED + ": the host of " + origin + " cannot be resolved,"
                        + " so its address cannot be checked");
            }
        }
        for (InetAddress address : addresses) {
            String kind = kind(address, named);
            if (kind != null && allowed.stream().noneMatch(block -> block.contains(address))) {
                throw refused(origin, kind);
            }
        }
    }

    private static AddressRefusedException refused(String origin, String kind) {
        return new AddressRefusedException(REFUSED + ": " + origin + " is " + kind + ", which dc does not reach"
                + " unless the operator allows it (" + ALLOWED_KEY + ")");
    }

    /**
     * The kind of address dc must not reach, or {@code null} for one it may.
     *
     * @param given the address
     * @param named whether the text names its host: then only a metadata address is one
     * @return the kind, in words, or {@code null}
     */
    static String kind(InetAddress given, boolean named) {
        InetAddress address = embedded(given);
        if (METADATA.contains(address) || METADATA.contains(given)) {
            return "a cloud's metadata service";
        }
        if (named) {
            return null;
        }
        if (address.isLoopbackAddress()) {
            return "a loopback address";
        }
        if (address.isLinkLocalAddress()) {
            return "a link-local address";
        }
        if (address.isAnyLocalAddress() || THIS_NETWORK.contains(address)) {
            return "an unspecified address";
        }
        if (address.isMulticastAddress() || BROADCAST.equals(address)) {
            return "a multicast or broadcast address";
        }
        if (address.isSiteLocalAddress() || PRIVATE_10.contains(address) || PRIVATE_172.contains(address)
                || PRIVATE_192.contains(address) || UNIQUE_LOCAL.contains(address)) {
            return "a private address";
        }
        if (SHARED.contains(address)) {
            return "a shared address";
        }
        return null;
    }

    // the IPv4 address an IPv6 address carries (mapped, or behind the NAT64 prefix), or the address itself
    private static InetAddress embedded(InetAddress address) {
        if (!(address instanceof Inet6Address)) {
            return address;
        }
        byte[] bytes = address.getAddress();
        boolean mapped = true;
        for (int i = 0; i < 10; i++) {
            mapped &= bytes[i] == 0;
        }
        mapped &= bytes[10] == (byte) 0xff && bytes[11] == (byte) 0xff;
        if (!mapped && !NAT64.contains(address)) {
            return address;
        }
        byte[] four = {bytes[12], bytes[13], bytes[14], bytes[15]};
        try {
            return InetAddress.getByAddress(four);
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    // a host name in lower case, without a trailing dot or the brackets of an IPv6 literal
    private static String name(String host) {
        String name = host.toLowerCase(Locale.ROOT);
        if (name.startsWith("[") && name.endsWith("]")) {
            name = name.substring(1, name.length() - 1);
        }
        while (name.endsWith(".")) {
            name = name.substring(0, name.length() - 1);
        }
        return name;
    }

    // an IPv4 address in four parts, or an IPv6 address
    private static boolean isLiteral(String host) {
        if (host.contains(":")) {
            return true;
        }
        return host.matches("\\d{1,3}(\\.\\d{1,3}){3}");
    }

    private static int width(String literal) {
        return InetAddress.ofLiteral(literal) instanceof Inet4Address ? 32 : 128;
    }

    @Override
    public String toString() {
        return "AddressGuard[allowed=" + allowed.size() + " blocks and " + allowedNames.size() + " names, mapped="
                + mapped.size() + " origins]";
    }

    // a block of addresses, a CIDR
    private record Block(byte[] network, int prefix) {

        static Block of(String cidr) {
            int slash = cidr.indexOf('/');
            String literal = cidr.substring(0, slash);
            if (!isLiteral(literal)) {
                throw new IllegalArgumentException("not an address");
            }
            byte[] network = InetAddress.ofLiteral(literal).getAddress();
            int prefix = Integer.parseInt(cidr.substring(slash + 1));
            if (prefix < 0 || prefix > network.length * 8) {
                throw new IllegalArgumentException("not a prefix");
            }
            return new Block(network, prefix);
        }

        boolean contains(InetAddress address) {
            byte[] bytes = address.getAddress();
            if (bytes.length != network.length) {
                return false;
            }
            int whole = prefix / 8;
            for (int i = 0; i < whole; i++) {
                if (bytes[i] != network[i]) {
                    return false;
                }
            }
            int rest = prefix % 8;
            if (rest == 0) {
                return true;
            }
            int mask = (0xff << (8 - rest)) & 0xff;
            return (bytes[whole] & mask) == (network[whole] & mask);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Block(byte[] otherNetwork, int otherPrefix) && prefix == otherPrefix
                    && java.util.Arrays.equals(network, otherNetwork);
        }

        @Override
        public int hashCode() {
            return 31 * java.util.Arrays.hashCode(network) + prefix;
        }

        @Override
        public String toString() {
            return "Block[" + prefix + "]";
        }
    }
}
