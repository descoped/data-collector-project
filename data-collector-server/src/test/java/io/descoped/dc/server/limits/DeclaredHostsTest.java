package io.descoped.dc.server.limits;

import io.descoped.dc.api.model.Specification;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The hosts the operator declares for clients outside dc: an origin and the lines of a {@code limits} block, held to
 * the language's own rules, each mistake told by its key, its code and its line, never by the value.
 */
class DeclaredHostsTest {

    private static final String VENDOR = DeclaredHosts.PREFIX + "vendor.";

    private static String refused(Map<String, String> configuration) {
        return assertThrows(IllegalArgumentException.class, () -> DeclaredHosts.of(configuration)).getMessage();
    }

    private static String refusedLimits(String limits) {
        return refused(Map.of(VENDOR + "origin", "https://api.vendor.example", VENDOR + "limits", limits));
    }

    @Test
    void thatTheLinesAreThoseOfALimitsBlock() {
        Map<URI, Specification> hosts = DeclaredHosts.of(Map.of("data.collector.limits.lease", "PT1S",
                VENDOR + "origin", "https://api.vendor.example",
                VENDOR + "limits", """
                        at most 2 at once
                        budget 400000 per 1m {
                          left from header "x-left"
                        }
                        cost 1000 or jq '.usage.total'""",
                DeclaredHosts.PREFIX + "other.origin", "http://other.example:8080"));
        assertEquals(2, hosts.size());
        Specification vendor = hosts.get(URI.create("https://api.vendor.example"));
        assertEquals(2, vendor.source().limits().atOnce());
        assertEquals(400_000, vendor.source().limits().budgets().getFirst().units());
        assertEquals(1, vendor.source().limits().costs().size());
        assertNull(hosts.get(URI.create("http://other.example:8080")).source().limits().atOnce());
    }

    @Test
    void thatAMistakeIsToldByItsKeyItsCodeAndItsLine() {
        assertEquals(VENDOR + "limits is not the lines of a limits block: limits.reserved-status in line 1",
                refusedLimits("busy when status 404"));
        String word = refusedLimits("at most 2 at once\nat most quick");
        assertEquals(VENDOR + "limits is not the lines of a limits block: syntax.", word.substring(0,
                (VENDOR + "limits is not the lines of a limits block: syntax.").length()));
        assertEquals(" in line 2", word.substring(word.length() - " in line 2".length()));
        assertEquals(VENDOR + "limits declares more than the lines of a limits block",
                refusedLimits("}\nlimits for \"https://files.example\" {\nat most 1 at once"));
    }

    @Test
    void thatAnUnknownKeyAndAMissingOrWrongOriginStopTheStart() {
        assertEquals("The key " + VENDOR + "limit is unknown: a host is declared with " + DeclaredHosts.PREFIX
                + "<name>.origin and " + DeclaredHosts.PREFIX + "<name>.limits",
                refused(Map.of(VENDOR + "limit", "x")));
        assertEquals(VENDOR + "origin is missing", refused(Map.of(VENDOR + "limits", "at most 1 at once")));
        assertEquals(VENDOR + "origin is not an origin: http:// or https://, a host and an optional port, with no"
                + " path, query or fragment", refused(Map.of(VENDOR + "origin", "https://api.vendor.example/v1")));
    }
}
