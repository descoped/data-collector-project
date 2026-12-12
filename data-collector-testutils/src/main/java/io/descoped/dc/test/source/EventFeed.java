package io.descoped.dc.test.source;

import io.descoped.dc.testkit.simulator.SimulatedSource;
import io.descoped.dc.testkit.simulator.SourceExchange;
import io.descoped.dc.testkit.simulator.SourceHost;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;

/**
 * The event feed of dc's own tests: a source of the test kit's kind, served on a {@link SourceHost} under the name
 * {@value #NAME}, so its paths are those of the mock data of 2.x's test server and it gives the same bytes.
 * <ul>
 *     <li>{@code /api/events?position=p&pageSize=s&stopAt=t&gzip=true}: the entries from {@code p} (1 by default), at
 *     most {@code s} (50), none from {@code t} on (25; {@code -1} for no end), each with its event id, the position
 *     plus 1000; as JSON, {@code [{"id":"1","event-id":"1001"}, ...]}, or as XML, a {@code feed} of {@code entry}
 *     elements with a link to the next page, by what the request accepts (its {@code Accept}, else its
 *     {@code Content-Type}; JSON for none and for any), and its body gzip compressed with {@code gzip=true}, with no
 *     {@code Content-Encoding};</li>
 *     <li>{@code /api/events/n}: the entry at {@code n}, alone, in JSON or XML as the list gives it; with
 *     {@code failWithStatusCode=c} answered {@code c} with an empty body from the position {@code failAt} on (from the
 *     first without it);</li>
 *     <li>{@code /api/large-array?items=n&payloadBytes=k}: a JSON array of {@code n} objects (1000)
 *     {@code {"id":1,"payload":"abc..."}} with {@code k} letters (1024) in each, streamed;</li>
 *     <li>any other path: {@code 404} with {@code Not found: <path>}.</li>
 * </ul>
 * A test serves it on a host of its own ({@link #serve()}) and names its URLs with {@link #url(SourceHost, String)}.
 */
public final class EventFeed implements SimulatedSource {

    /**
     * The name the feed is served under, the first element of its paths.
     */
    public static final String NAME = "api";

    /**
     * The offset of an entry's event id from its position.
     */
    public static final int EVENT_ID_OFFSET = 1000;

    private static final String JSON = "application/json";
    private static final String XML = "application/xml";
    private static final String TEXT = "text/plain";

    /**
     * Creates a feed; {@link #serve()} starts a host that serves one.
     */
    public EventFeed() {
        // the feed holds nothing: each answer is made from its request
    }

    /**
     * Starts a host on the loopback address that serves a feed under {@value #NAME}; the caller closes it.
     *
     * @return the host
     */
    public static SourceHost serve() {
        return SourceHost.start().serve(NAME, new EventFeed());
    }

    /**
     * The URL of a path of the feed on a host that serves it.
     *
     * @param host the host
     * @param path the path and its query, from {@code /api}, such as {@code /api/events?position=1}
     * @return the URL, such as {@code http://127.0.0.1:41234/api/events?position=1}
     */
    public static String url(SourceHost host, String path) {
        return root(host) + Objects.requireNonNull(path, "path");
    }

    /**
     * The URL of the host's root, which a text that names the feed's paths from {@code /api} takes for its base, and a
     * host mapping sends an origin to.
     *
     * @param host the host
     * @return the URL, such as {@code http://127.0.0.1:41234}
     */
    public static String root(SourceHost host) {
        String feed = host.url(NAME);
        return feed.substring(0, feed.length() - NAME.length() - 1);
    }

    @Override
    public void serve(SourceExchange exchange) throws IOException {
        String target = exchange.target();
        int question = target.indexOf('?');
        String path = question < 0 ? target : target.substring(0, question);
        if (path.isEmpty()) {
            notFound(exchange, path);
            return;
        }
        Map<String, String> query = query(question < 0 ? "" : target.substring(question + 1));
        String[] elements = path.substring(1).split("/", -1);
        boolean get = "GET".equals(exchange.method());
        if (get && elements.length == 1 && "events".equals(elements[0])) {
            list(exchange, path, query);
        } else if (get && elements.length == 2 && "events".equalsIgnoreCase(elements[0])) {
            item(exchange, path, Integer.parseInt(elements[1]), query);
        } else if (get && elements.length == 1 && "large-array".equals(elements[0])) {
            largeArray(exchange, query);
        } else {
            notFound(exchange, path);
        }
    }

    private static void list(SourceExchange exchange, String path, Map<String, String> query) throws IOException {
        boolean gzip = Boolean.parseBoolean(query.getOrDefault("gzip", "false"));
        int position = number(query, "position", 1);
        int pageSize = number(query, "pageSize", 50);
        int stopAt = number(query, "stopAt", 25);
        String type = accepted(exchange);
        String body;
        if (JSON.equals(type)) {
            body = listJson(position, pageSize, stopAt);
        } else if (XML.equals(type)) {
            String next = "http://" + host(exchange) + "/" + NAME + path + "?position=" + (position + pageSize)
                    + "&pageSize=" + pageSize + (stopAt == -1 ? "" : "&stopAt=" + stopAt);
            body = listXml(position, pageSize, stopAt, next);
        } else {
            notFound(exchange, path);
            return;
        }
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.answer(200, type(type), gzip ? gzip(bytes) : bytes);
    }

    private static void item(SourceExchange exchange, String path, int position, Map<String, String> query)
            throws IOException {
        int failWith = number(query, "failWithStatusCode", -1);
        int failAt = number(query, "failAt", -1);
        if (failWith > -1 && failAt <= position) {
            exchange.answer(failWith, type(TEXT), new byte[0]);
            return;
        }
        String type = accepted(exchange);
        String body;
        if (JSON.equals(type)) {
            body = "{\"id\":\"" + position + "\",\"event-id\":\"" + (position + EVENT_ID_OFFSET) + "\"}";
        } else if (XML.equals(type)) {
            body = "<?xml version=\"1.0\" encoding=\"utf-8\"?>" + entry(position);
        } else {
            notFound(exchange, path);
            return;
        }
        exchange.answer(200, type(type), body.getBytes(StandardCharsets.UTF_8));
    }

    // written item by item, so the host never holds the array; one payload is held, so a test chooses a size it can
    private static void largeArray(SourceExchange exchange, Map<String, String> query) throws IOException {
        int items = Math.max(0, number(query, "items", 1000));
        int payloadBytes = Math.max(0, number(query, "payloadBytes", 1024));
        byte[] payload = new byte[payloadBytes];
        for (int i = 0; i < payloadBytes; i++) {
            payload[i] = (byte) ('a' + i % 26);
        }
        try (OutputStream out = new BufferedOutputStream(exchange.stream(200, type(JSON)), 64 * 1024)) {
            out.write('[');
            for (int id = 1; id <= items; id++) {
                if (id > 1) {
                    out.write(',');
                }
                out.write(("{\"id\":" + id + ",\"payload\":\"").getBytes(StandardCharsets.UTF_8));
                out.write(payload);
                out.write("\"}".getBytes(StandardCharsets.UTF_8));
            }
            out.write(']');
        }
    }

    private static void notFound(SourceExchange exchange, String path) throws IOException {
        exchange.answer(404, type(TEXT), ("Not found: /" + NAME + path).getBytes(StandardCharsets.UTF_8));
    }

    // the entries of a page: none from stopAt on
    private static List<Integer> entries(int position, int pageSize, int stopAt) {
        if (stopAt != -1 && position >= stopAt) {
            return List.of();
        }
        return Stream.iterate(position, n -> n + 1).limit(Math.max(0, pageSize)).toList();
    }

    private static String listJson(int position, int pageSize, int stopAt) {
        StringBuilder json = new StringBuilder("[");
        for (int n : entries(position, pageSize, stopAt)) {
            if (json.length() > 1) {
                json.append(',');
            }
            json.append("{\"id\":\"").append(n).append("\",\"event-id\":\"").append(n + EVENT_ID_OFFSET)
                    .append("\"}");
        }
        return json.append(']').toString();
    }

    private static String listXml(int position, int pageSize, int stopAt, String next) {
        List<Integer> entries = entries(position, pageSize, stopAt);
        StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?><feed>");
        if (!entries.isEmpty()) {
            // the link escaped as XML escapes text: each & as &amp;
            xml.append("<link rel=\"next\" href=\"").append(next.replace("&", "&amp;")).append("\" />");
        }
        entries.forEach(n -> xml.append(entry(n)));
        return xml.append("</feed>").toString();
    }

    private static String entry(int position) {
        return "<entry><id>" + position + "</id><event-id>" + (position + EVENT_ID_OFFSET) + "</event-id></entry>";
    }

    // the media type a request asks for: the first of its Accept, else of its Content-Type, without parameters; JSON
    // when it asks for none or any (*/*)
    private static String accepted(SourceExchange exchange) {
        return Stream.of("Accept", "Content-Type")
                .map(name -> header(exchange, name))
                .filter(Objects::nonNull)
                .map(value -> value.split(",", 2)[0].split(";", 2)[0].strip())
                .filter(type -> !"*/*".equals(type))
                .findFirst().orElse(JSON);
    }

    // the host and port the request was sent to, as its Host header names them
    private static String host(SourceExchange exchange) {
        return Objects.requireNonNullElse(header(exchange, "Host"), "localhost");
    }

    private static String header(SourceExchange exchange, String name) {
        return exchange.headers().entrySet().stream()
                .filter(header -> header.getKey().equalsIgnoreCase(name) && !header.getValue().isEmpty())
                .map(header -> header.getValue().getFirst())
                .findFirst().orElse(null);
    }

    // a number of the query; one that is not a number is -1, one that is not there its default
    private static int number(Map<String, String> query, String name, int otherwise) {
        String value = query.get(name);
        if (value == null) {
            return otherwise;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException _) {
            return -1;
        }
    }

    // the first value of each parameter of a query, decoded
    private static Map<String, String> query(String query) {
        Map<String, String> parameters = new LinkedHashMap<>();
        if (query.isEmpty()) {
            return parameters;
        }
        for (String pair : query.split("&")) {
            int equals = pair.indexOf('=');
            String name = decode(equals < 0 ? pair : pair.substring(0, equals));
            parameters.putIfAbsent(name, equals < 0 ? "" : decode(pair.substring(equals + 1)));
        }
        return parameters;
    }

    private static String decode(String text) {
        return URLDecoder.decode(text, StandardCharsets.UTF_8);
    }

    private static Map<String, List<String>> type(String type) {
        return Map.of("Content-Type", List.of(type));
    }

    private static byte[] gzip(byte[] data) {
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(compressed)) {
            gzip.write(data);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return compressed.toByteArray();
    }
}
