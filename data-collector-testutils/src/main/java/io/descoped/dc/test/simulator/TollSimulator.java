package io.descoped.dc.test.simulator;

import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Toll's declaration clearance feed (Tvinn), {@code GET .../api/declaration/declaration-clearance-feed/atom?marker=&limit=&direction=forward}.
 * Toll has no public documentation of this feed, so this follows the shape the specifications expect and is
 * <em>regression only</em>: an Atom feed of {@value #ENTRIES} made-up declarations, oldest first. {@code marker=last}
 * starts at the oldest entry, any other marker is the id of an entry and the page starts after it; a page holds at
 * most {@code limit} entries, oldest first, and links to the next page forward as {@code rel="previous"} with the newest
 * id on the page as its marker. An empty page has no such link, which ends the feed. An unknown marker gets 404, a
 * {@code limit} that is not a positive number 400.
 * The request must carry no {@code Authorization} header (the client certificate is the credential, which plain
 * HTTP on the test server cannot show) or a Maskinporten token with the scope {@value #SCOPE}; another gets 401.
 * Links name the host {@value #HOST}, whatever host the request reached, so a page's bytes do not depend on the
 * test server's port.
 */
public final class TollSimulator implements SimulatedSource {

    /**
     * The source's name, its path under {@code /simulated}.
     */
    public static final String NAME = "toll";

    static final int ENTRIES = 45;
    static final String SCOPE = "toll:declaration/clearance/feed.read";
    static final String HOST = "https://api-test.toll.no";
    static final String FEED_PATH = "/api/declaration/declaration-clearance-feed/atom";
    static final Instant FIRST = Instant.parse("2026-01-05T08:00:00Z");
    static final String TEXT = "text/plain";
    static final String LINK = "    <link href=\"";

    private final MaskinportenSimulator maskinporten;
    private final List<String> requests = new CopyOnWriteArrayList<>();

    TollSimulator(MaskinportenSimulator maskinporten) {
        this.maskinporten = maskinporten;
    }

    /**
     * The requests since the last {@link #reset}, each as its method and target, in order.
     *
     * @return the requests
     */
    public List<String> requests() {
        return List.copyOf(requests);
    }

    /**
     * Forgets the requests.
     */
    public void reset() {
        requests.clear();
    }

    static String id(int index) {
        return "urn:uuid:" + UUID.nameUUIDFromBytes(("toll-clearance-" + index).getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public void handle(HttpServerExchange exchange, String path) throws IOException {
        String query = exchange.getQueryString();
        requests.add(exchange.getRequestMethod() + " " + path + (query.isEmpty() ? "" : "?" + query));
        if (!FEED_PATH.equals(path) || !"GET".equals(exchange.getRequestMethod().toString())) {
            send(exchange, 404, TEXT, "");
            return;
        }
        String authorization = exchange.getRequestHeaders().getFirst(Headers.AUTHORIZATION);
        if (authorization != null && !maskinporten.scopeOf(authorization).map(scope -> List.of(scope.split(" ")).contains(SCOPE)).orElse(false)) {
            send(exchange, 401, TEXT, "");
            return;
        }
        Map<String, String> parameters = parameters(query);
        String marker = parameters.getOrDefault("marker", "last");
        int limit = limit(parameters.getOrDefault("limit", "25"));
        if (limit < 1) {
            send(exchange, 400, TEXT, "limit must be a positive number");
            return;
        }
        int from;
        if ("last".equals(marker)) {
            from = 0;
        } else {
            from = -1;
            for (int i = 0; i < ENTRIES; i++) {
                if (id(i).equals(marker)) {
                    from = i + 1;
                    break;
                }
            }
            if (from < 0) {
                send(exchange, 404, TEXT, "");
                return;
            }
        }
        List<Integer> page = new ArrayList<>();
        for (int i = from; i < Math.min(ENTRIES, from + limit); i++) {
            page.add(i);
        }
        send(exchange, 200, "application/atom+xml", feed(marker, limit, page));
    }

    static String feed(String marker, int limit, List<Integer> page) {
        String feedUrl = HOST + FEED_PATH;
        StringBuilder xml = new StringBuilder();
        xml.append("<feed xmlns=\"http://www.w3.org/2005/Atom\">\n");
        xml.append("    <id>urn:uuid:").append(UUID.nameUUIDFromBytes("toll-clearance-feed".getBytes(StandardCharsets.UTF_8))).append("</id>\n");
        xml.append("    <title type=\"text\">declaration-clearance-feed</title>\n");
        xml.append(LINK).append(feedUrl).append("\" rel=\"current\"/>\n");
        xml.append(LINK).append(link(feedUrl, marker, limit, "forward")).append("\" rel=\"self\"/>\n");
        if (!page.isEmpty()) {
            xml.append(LINK).append(link(feedUrl, id(page.getLast()), limit, "forward")).append("\" rel=\"previous\"/>\n");
            xml.append(LINK).append(link(feedUrl, id(page.getFirst()), limit, "backward")).append("\" rel=\"next\"/>\n");
        }
        xml.append(LINK).append(link(feedUrl, "last", limit, "backward")).append("\" rel=\"last\"/>\n");
        xml.append("    <updated>").append(page.isEmpty() ? FIRST : time(page.getLast())).append("</updated>\n");
        for (int i : page) {
            xml.append(entry(i, feedUrl));
        }
        xml.append("</feed>\n");
        return xml.toString();
    }

    static int limit(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    static Instant time(int index) {
        return FIRST.plusSeconds(60L * index);
    }

    static String entry(int index, String feedUrl) {
        String declaration = String.format("000000000-20260105-%05d-1", index + 1);
        String message = UUID.nameUUIDFromBytes(("toll-message-" + index).getBytes(StandardCharsets.UTF_8)).toString();
        return "    <entry>\n"
                + "        <content type=\"application/xml\">\n"
                + "            <konvolutt xmlns=\"http://www.toll.no/konvolutt\">\n"
                + "                <metadata>\n"
                + "                    <versjon>2.1.1</versjon>\n"
                + "                    <meldings-id>" + message + "</meldings-id>\n"
                + "                    <tidsstempel>" + time(index) + "</tidsstempel>\n"
                + "                    <type>XML</type>\n"
                + "                </metadata>\n"
                + "                <data>\n"
                + "                    <deklarasjon>\n"
                + "                        <deklarasjonsid>" + declaration + "</deklarasjonsid>\n"
                + "                        <behandlingsstatus>95</behandlingsstatus>\n"
                + "                        <ekspressfortolling>false</ekspressfortolling>\n"
                + "                    </deklarasjon>\n"
                + "                </data>\n"
                + "            </konvolutt>\n"
                + "        </content>\n"
                + "        <title type=\"text\">[" + declaration + "-95] [" + message + "]</title>\n"
                + "        <id>" + id(index) + "</id>\n"
                + "        <link href=\"" + feedUrl + "/entries/" + id(index) + "\" rel=\"self\"/>\n"
                + "        <updated>" + time(index) + "</updated>\n"
                + "        <published>" + time(index) + "</published>\n"
                + "    </entry>\n";
    }

    static String link(String feedUrl, String marker, int limit, String direction) {
        return feedUrl + "?marker=" + marker + "&amp;limit=" + limit + "&amp;direction=" + direction;
    }

    static Map<String, String> parameters(String query) {
        Map<String, String> parameters = new LinkedHashMap<>();
        for (String pair : query.split("&")) {
            int equals = pair.indexOf('=');
            if (equals > 0) {
                parameters.putIfAbsent(pair.substring(0, equals), URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8));
            }
        }
        return parameters;
    }

    static void send(HttpServerExchange exchange, int status, String contentType, String body) {
        exchange.setStatusCode(status);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, contentType);
        exchange.getResponseSender().send(body, StandardCharsets.UTF_8);
    }
}
