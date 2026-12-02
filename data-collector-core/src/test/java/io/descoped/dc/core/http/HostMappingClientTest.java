package io.descoped.dc.core.http;

import io.descoped.dc.api.http.Client;
import io.descoped.dc.api.http.Request;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpRequest;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HostMappingClientTest {

    static final Client CLIENT = Client.newClient();

    static String mapped(String mapping, String url) {
        HostMappingClient client = (HostMappingClient) HostMappingClient.of(CLIENT, mapping);
        Request request = Request.newRequestBuilder().GET().url(url).header("accept", "application/json").build();
        HttpRequest httpRequest = (HttpRequest) client.map(request).getDelegate();
        assertEquals(Map.of("accept", java.util.List.of("application/json")), httpRequest.headers().map(), "the headers are kept");
        return httpRequest.uri().toString();
    }

    @Test
    void thatAnEmptyMappingLeavesTheClientAsItIs() {
        assertSame(CLIENT, HostMappingClient.of(CLIENT, null));
        assertSame(CLIENT, HostMappingClient.of(CLIENT, " ; "));
    }

    @Test
    void thatAMappedOriginGoesToTheBaseURLWithItsPathAndQuery() {
        String mapping = "https://data.brreg.no=http://localhost:9999/recorded/brreg/";
        assertEquals("http://localhost:9999/recorded/brreg/enhetsregisteret/api/enheter?page=0&size=20",
                mapped(mapping, "https://data.brreg.no/enhetsregisteret/api/enheter?page=0&size=20"));
        assertEquals("http://localhost:9999/recorded/brreg/a%20b",
                mapped(mapping, "https://DATA.brreg.no:443/a%20b"), "host case and the default port do not matter");
    }

    @Test
    void thatAnotherOriginIsNotMapped() {
        String mapping = "https://data.brreg.no=http://localhost:9999/recorded/brreg; https://a.test:8443=http://localhost:1";
        assertEquals("http://data.brreg.no/x", mapped(mapping, "http://data.brreg.no/x"), "another scheme");
        assertEquals("https://a.test/x", mapped(mapping, "https://a.test/x"), "another port");
        assertEquals("http://localhost:1/x", mapped(mapping, "https://a.test:8443/x"));
    }

    @Test
    void thatABadMappingIsRefusedWithoutItsValue() {
        for (String mapping : new String[]{"https://secret.test", "https://secret.test/path=http://localhost",
                "secret=http://localhost", "ftp://secret.test=http://localhost", "https://secret.test=http://localhost?secret=1",
                "https://secret.test:443=http://localhost;https://secret.test=http://localhost:2"}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> HostMappingClient.parse(mapping), mapping);
            assertTrue(e.getMessage().matches(java.util.regex.Pattern.quote(HostMappingClient.SETTING) + ": pair [12] .*"), e.getMessage());
            assertFalse(e.getMessage().contains("secret"), "the value stays out of the message: " + e.getMessage());
        }
    }

    @Test
    void thatOriginsAreNormalised() {
        assertEquals("https://a.test", HostMappingClient.origin(URI.create("HTTPS://A.test:443/x")));
        assertEquals("http://a.test:8080", HostMappingClient.origin(URI.create("http://a.test:8080")));
    }
}
