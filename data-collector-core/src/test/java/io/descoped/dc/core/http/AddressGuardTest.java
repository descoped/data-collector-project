package io.descoped.dc.core.http;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The guard against addresses dc must not reach, with a resolver of the test's: no name is resolved by the system.
 */
class AddressGuardTest {

    // the addresses the test gives each name; any other name has none
    static final Map<String, List<InetAddress>> NAMES = Map.of(
            "intranet.test", List.of(InetAddress.ofLiteral("10.1.2.3")),
            "public.test", List.of(InetAddress.ofLiteral("192.0.2.10")),
            "mixed.test", List.of(InetAddress.ofLiteral("192.0.2.10"), InetAddress.ofLiteral("192.168.1.1")),
            "sneaky.test", List.of(InetAddress.ofLiteral("169.254.169.254")),
            "v6.test", List.of(InetAddress.ofLiteral("fd12::1")));

    static final AddressGuard.Resolver RESOLVER = host -> {
        List<InetAddress> addresses = NAMES.get(host);
        if (addresses == null) {
            throw new UnknownHostException("no address");
        }
        return addresses;
    };

    static AddressGuard guard(Map<String, String> configuration) {
        return AddressGuard.of(configuration, RESOLVER);
    }

    // every kind of address dc must not reach is refused on a URL the text does not name, with its kind and origin,
    // never the address; an IPv4 address inside an IPv6 one is read as the IPv4 address
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "http://127.0.0.1/x | loopback",
            "http://[::1]/x | loopback",
            "http://169.254.1.1/x | link-local",
            "http://[fe80::1]/x | link-local",
            "http://10.0.0.1/x | private",
            "http://172.20.0.1/x | private",
            "http://192.168.0.1/x | private",
            "http://[fd12::1]/x | private",
            "https://v6.test/x | private",
            "http://100.64.0.1/x | shared",
            "http://0.0.0.0/x | unspecified",
            "http://[::]/x | unspecified",
            "http://224.0.0.1/x | multicast",
            "http://255.255.255.255/x | broadcast",
            "http://[::ffff:10.0.0.1]/x | private",
            "http://[64:ff9b::a00:1]/x | private",
            "https://intranet.test/x | private",
            "https://mixed.test/x | private",
            "http://169.254.169.254/x | metadata",
            "http://[fd00:ec2::254]/x | metadata",
            "http://[fd20:ce::254]/x | metadata",
            "http://[fd00:c1::a9fe:a9fe]/x | metadata",
            "http://100.100.100.200/x | metadata",
            "http://metadata.google.internal/x | metadata",
            "http://METADATA.google.internal./x | metadata",
            "https://sneaky.test/x | metadata"})
    void thatAnAddressDcMustNotReachIsRefused(String url, String kind) {
        AddressGuard.AddressRefusedException refused = assertThrows(AddressGuard.AddressRefusedException.class,
                () -> guard(Map.of()).check(url, false));
        assertTrue(refused.getMessage().startsWith(AddressGuard.REFUSED + ": "), refused.getMessage());
        assertTrue(refused.getMessage().contains(kind), refused.getMessage());
        assertFalse(refused.getMessage().contains("/x"), refused.getMessage());
        assertFalse(refused.getMessage().contains("10.1.2.3") || refused.getMessage().contains("192.168.1.1"),
                refused.getMessage());
    }

    // a public address passes
    @Test
    void thatAPublicAddressPasses() {
        AddressGuard guard = guard(Map.of());
        assertDoesNotThrow(() -> guard.check("https://public.test/x", false));
        assertDoesNotThrow(() -> guard.check("https://192.0.2.10/x", false));
        assertDoesNotThrow(() -> guard.check("https://[2001:db8::1]/x", false));
    }

    // a host the text names is the author's choice: only a metadata address is refused, by its name, its literal, or
    // what it resolves to; a name that cannot be resolved is left to the client
    @Test
    void thatANamedHostIsRefusedOnlyForAMetadataAddress() {
        AddressGuard guard = guard(Map.of());
        assertDoesNotThrow(() -> guard.check("https://intranet.test/x", true));
        assertDoesNotThrow(() -> guard.check("http://127.0.0.1:8080/x", true));
        assertDoesNotThrow(() -> guard.check("https://unknown.test/x", true));
        for (String url : List.of("https://sneaky.test/x", "http://169.254.169.254/x",
                "http://metadata.google.internal/x", "http://[fd20:ce::254]/x",
                "http://[fd00:c1::a9fe:a9fe]/x")) {
            assertThrows(AddressGuard.AddressRefusedException.class, () -> guard.check(url, true), url);
        }
    }

    // a name that cannot be resolved, on a URL the text does not name, cannot be checked: it fails, as unresolved
    @Test
    void thatAnUnresolvedNameTheTextDoesNotNameFails() {
        AddressGuard.AddressRefusedException refused = assertThrows(AddressGuard.AddressRefusedException.class,
                () -> guard(Map.of()).check("https://unknown.test/x", false));
        assertTrue(refused.getMessage().startsWith(AddressGuard.UNRESOLVED + ": "), refused.getMessage());
    }

    // the operator's allow list: a block, an address, or a host name, which lets a metadata address pass too
    @Test
    void thatTheAllowListLetsAnAddressPass() {
        AddressGuard guard = guard(Map.of(AddressGuard.ALLOWED_KEY,
                "10.0.0.0/8, 192.168.1.1 fd00::/8\nmetadata.google.internal"));
        assertDoesNotThrow(() -> guard.check("https://intranet.test/x", false));
        assertDoesNotThrow(() -> guard.check("https://mixed.test/x", false));
        assertDoesNotThrow(() -> guard.check("https://v6.test/x", false));
        assertDoesNotThrow(() -> guard.check("http://metadata.google.internal/x", false));
        assertThrows(AddressGuard.AddressRefusedException.class, () -> guard.check("http://172.16.0.1/x", false));
        assertThrows(AddressGuard.AddressRefusedException.class, () -> guard.check("http://192.168.1.2/x", false));
        assertThrows(AddressGuard.AddressRefusedException.class, () -> guard.check("https://sneaky.test/x", false));
        AddressGuard byName = guard(Map.of(AddressGuard.ALLOWED_KEY, "intranet.test"));
        assertDoesNotThrow(() -> byName.check("https://INTRANET.test./x", false));
    }

    // an entry of the allow list that is not one refuses the configuration, naming the key and the entry's number,
    // never its value
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"10.0.0.0/33", "999.1.1.1", "secret_value!", "10.0.0.0/x", "2852039166",
            "010.0.0.0/8", "0xa9.0xfe.0xa9.0xfe"})
    void thatAWrongEntryOfTheAllowListIsRefused(String entry) {
        Map<String, String> configuration = Map.of(AddressGuard.ALLOWED_KEY, "10.0.0.0/8, " + entry);
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, () -> guard(configuration));
        assertEquals(AddressGuard.ALLOWED_KEY + ": entry 2 is not a CIDR, an address or a host name",
                refused.getMessage());
    }

    // an origin the host mapping sends elsewhere is the operator's choice: it is not resolved, and passes
    @Test
    void thatAMappedOriginPasses() {
        AtomicInteger resolved = new AtomicInteger();
        AddressGuard guard = AddressGuard.of(Map.of("data.collector.http.host-mapping",
                "https://intranet.test=http://localhost:9999/sim"), host -> {
            resolved.incrementAndGet();
            return RESOLVER.resolve(host);
        });
        assertDoesNotThrow(() -> guard.check("https://intranet.test/x", false));
        assertEquals(0, resolved.get());
        assertThrows(AddressGuard.AddressRefusedException.class, () -> guard.check("http://intranet.test/x", false),
                "another scheme is another origin");
    }

    // a number that is not an IPv4 address in its canonical form, which a parser of the old forms of IPv4 (a
    // browser's, or the C library's) reads as an address, here each a form of the metadata address or of a private
    // one, is refused on every path: a host the text does not name, one it names, and one a fetcher of a plug-in
    // fetches, by its name alone; no name is resolved
    @ParameterizedTest
    @CsvSource({
            "http://2852039166/latest",
            "http://169.254.43518/latest",
            "http://169.16689662/latest",
            "http://0xa9.0xfe.0xa9.0xfe/latest",
            "http://0xa9fea9fe/latest",
            "http://0251.0376.0251.0376/latest",
            "http://169.254.169.0254/latest",
            "http://0169.254.169.254/latest",
            "http://010.0.0.1/x",
            "http://167772161:8080/x",
            "http://user@2852039166/latest",
            "http://2852039166./latest"})
    void thatANumberInAnOldFormOfIpv4IsRefusedOnEveryPath(String url) {
        AddressGuard guard = AddressGuard.of(Map.of(), host -> {
            throw new AssertionError("resolved " + host);
        });
        for (AddressGuardCheck check : List.<AddressGuardCheck>of(u -> guard.check(u, false),
                u -> guard.check(u, true), guard::checkName)) {
            AddressGuard.AddressRefusedException refused = assertThrows(AddressGuard.AddressRefusedException.class,
                    () -> check.run(url), url);
            assertTrue(refused.refused(), refused.getMessage());
            assertTrue(refused.getMessage().contains("not an IPv4 address in its canonical form"),
                    refused.getMessage());
        }
    }

    // an IPv6 literal of the metadata address, or one that carries it, is read in its canonical form whatever its
    // spelling, and refused on every path
    @ParameterizedTest
    @CsvSource({
            "http://[::ffff:a9fe:a9fe]/latest",
            "http://[0:0:0:0:0:ffff:169.254.169.254]/latest",
            "http://[::ffff:169.254.169.254]/latest",
            "http://[::a9fe:a9fe]/latest",
            "http://[64:ff9b::a9fe:a9fe]/latest",
            "http://[FD00:EC2:0:0:0:0:0:254]/latest",
            "http://[fd00:0ec2:0000::0254]/latest"})
    void thatAnIpv6FormOfTheMetadataAddressIsRefusedOnEveryPath(String url) {
        AddressGuard guard = guard(Map.of());
        for (AddressGuardCheck check : List.<AddressGuardCheck>of(u -> guard.check(u, false),
                u -> guard.check(u, true), guard::checkName)) {
            AddressGuard.AddressRefusedException refused = assertThrows(AddressGuard.AddressRefusedException.class,
                    () -> check.run(url), url);
            assertTrue(refused.getMessage().contains("metadata service"), refused.getMessage());
        }
    }

    // a canonical IPv4 address, and a name whose last part is not a number, are read as before
    @Test
    void thatACanonicalAddressAndANameAreNotTakenForANumber() {
        AddressGuard guard = guard(Map.of());
        assertDoesNotThrow(() -> guard.check("https://192.0.2.10/x", false));
        assertDoesNotThrow(() -> guard.check("https://public.test/x", false));
        assertDoesNotThrow(() -> guard.checkName("https://0day.test/x"));
        assertDoesNotThrow(() -> guard.check("http://0.0.0.0/x", true), "the canonical form of an unspecified"
                + " address, which a host the text names may be");
    }

    // a refusal is told apart from a name that cannot be resolved by the exception, not by its message
    @Test
    void thatARefusalIsToldApartFromAnUnresolvedName() {
        AddressGuard guard = guard(Map.of());
        assertTrue(assertThrows(AddressGuard.AddressRefusedException.class,
                () -> guard.check("https://intranet.test/x", false)).refused());
        assertFalse(assertThrows(AddressGuard.AddressRefusedException.class,
                () -> guard.check("https://unknown.test/x", false)).refused());
    }

    // one way of checking a URL
    @FunctionalInterface
    interface AddressGuardCheck {
        void run(String url);
    }

    // a host a fetcher of a plug-in fetches is checked by its name and literal only, with nothing resolved
    @Test
    void thatANameIsCheckedWithoutResolvingIt() {
        AddressGuard guard = AddressGuard.of(Map.of(), host -> {
            throw new AssertionError("resolved " + host);
        });
        assertDoesNotThrow(() -> guard.checkName("https://sneaky.test/x"));
        assertThrows(AddressGuard.AddressRefusedException.class, () -> guard.checkName("http://169.254.169.254/x"));
        assertThrows(AddressGuard.AddressRefusedException.class,
                () -> guard.checkName("http://metadata.google.internal/x"));
    }
}
