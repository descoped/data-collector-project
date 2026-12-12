package io.descoped.dc.collectors.tolltvinn.simulator;

import io.descoped.dc.simulator.maskinporten.MaskinportenIssuer;
import io.descoped.dc.testkit.simulator.Documents;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.simulator.SimulatedSource;
import io.descoped.dc.testkit.simulator.SourceExchange;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static io.descoped.dc.testkit.simulator.Documents.TEXT;

/**
 * Toll's declaration clearance feed (Tvinn), {@code GET .../api/declaration/declaration-clearance-feed/atom?marker=&limit=&direction=forward}.
 * Toll has no public documentation of this feed, so this follows the shape the specifications expect and is
 * <em>regression only</em>: an Atom feed of {@value #ENTRIES} made-up declarations, oldest first. {@code marker=last}
 * starts at the oldest entry, any other marker is the id of an entry and the page starts after it; a page holds at
 * most {@code limit} entries, oldest first, and links to the next page forward as {@code rel="previous"} with the newest
 * id on the page as its marker. An empty page has no such link, which ends the feed. An unknown marker gets 404, a
 * {@code limit} that is not a positive number 400.
 * The request must carry no {@code Authorization} header (the client certificate is the credential, which plain
 * HTTP on the kit's host cannot show) or a Maskinporten token with the scope {@value #SCOPE}; another gets 401.
 * Links name the feed's origin, whatever host the request reached, so a page's bytes do not depend on the port of the
 * kit's host. It is a simulated source of that origin ({@link #origins()}), which a case serves
 * ({@code SpecificationCase.serve}); each test makes its own.
 */
public final class ClearanceFeed implements SimulatedSource {

    /**
     * How many declarations the feed holds.
     */
    public static final int ENTRIES = 45;
    static final String SCOPE = "toll:declaration/clearance/feed.read";
    /**
     * The path of the feed.
     */
    public static final String FEED_PATH = "/api/declaration/declaration-clearance-feed/atom";
    static final Instant FIRST = Instant.parse("2026-01-05T08:00:00Z");
    static final String LINK = "    <link href=\"";

    private final String origin;
    private final MaskinportenIssuer maskinporten;
    private final ScriptedSource source = new ScriptedSource();

    /**
     * The feed at an origin, whose tokens Maskinporten issues.
     *
     * @param origin       the feed's origin, such as {@code https://api.example.com}
     * @param maskinporten the issuer of the tokens it takes
     */
    public ClearanceFeed(String origin, MaskinportenIssuer maskinporten) {
        this.origin = origin;
        this.maskinporten = maskinporten;
        source.script(this::answer);
    }

    /**
     * The requests the feed got, each as its method and target, in order.
     *
     * @return the requests
     */
    public List<String> requests() {
        return source.lines();
    }

    /**
     * The id of a declaration's entry.
     *
     * @param index the declaration, from 0
     * @return the id, a URN of a UUID
     */
    public static String id(int index) {
        return "urn:uuid:" + UUID.nameUUIDFromBytes(("toll-clearance-" + index).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * The feed's origin.
     *
     * @return the origin
     */
    @Override
    public List<String> origins() {
        return List.of(origin);
    }

    @Override
    public void serve(SourceExchange exchange) throws IOException {
        source.serve(exchange);
    }

    Answer answer(Received request) {
        if (!FEED_PATH.equals(request.path()) || !"GET".equals(request.method())) {
            return Documents.answer(404, TEXT, "");
        }
        String authorization = request.header("Authorization");
        if (authorization != null && !maskinporten.scopeOf(authorization)
                .map(scope -> List.of(scope.split(" ")).contains(SCOPE)).orElse(false)) {
            return Documents.answer(401, TEXT, "");
        }
        Map<String, List<String>> parameters = Documents.query(request);
        String marker = Objects.requireNonNullElse(Documents.first(parameters, "marker"), "last");
        int limit = limit(Objects.requireNonNullElse(Documents.first(parameters, "limit"), "25"));
        if (limit < 1) {
            return Documents.answer(400, TEXT, "limit must be a positive number");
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
                return Documents.answer(404, TEXT, "");
            }
        }
        List<Integer> page = new ArrayList<>();
        for (int i = from; i < Math.min(ENTRIES, from + limit); i++) {
            page.add(i);
        }
        return Documents.answer(200, "application/atom+xml", feed(marker, limit, page));
    }

    String feed(String marker, int limit, List<Integer> page) {
        String feedUrl = origin + FEED_PATH;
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
        } catch (NumberFormatException _) {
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
}
