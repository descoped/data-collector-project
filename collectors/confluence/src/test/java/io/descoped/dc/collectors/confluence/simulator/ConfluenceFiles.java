package io.descoped.dc.collectors.confluence.simulator;

import io.descoped.dc.collectors.confluence.simulator.ConfluenceSite.Attachment;
import io.descoped.dc.testkit.simulator.Documents;
import io.descoped.dc.testkit.simulator.SimulatedSource;
import io.descoped.dc.testkit.simulator.SourceExchange;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The file host an attachment's download is redirected to, {@value ConfluenceSite#FILE_HOST}. Atlassian's files do not
 * say where the redirect leads, so this host is made up: it serves {@code GET /media/<fileId>/<version>?token=<token>}
 * with the bytes of that version and its media type, and answers 403 when the token of the URL is not the one the
 * redirect gave. It wants no {@code Authorization}, and keeps what each request carried, so that a test can show that a
 * bearer token never came. For the case the documentation does not settle, a test can make the host want the
 * gateway's bearer token ({@link #wantsBearer}), and it then answers 401 to a request without one. It is a simulated
 * source of that origin ({@link #origins()}), which a case serves ({@code SpecificationCase.serve}).
 */
public final class ConfluenceFiles implements SimulatedSource {

    /**
     * A request as the file host saw it.
     *
     * @param method        the method
     * @param target        the path and the query
     * @param authorization the {@code Authorization} header, or {@code null}
     * @param status        the status it was answered with
     */
    public record Seen(String method, String target, String authorization, int status) {
    }

    private final ConfluenceSite site;
    private final AtlassianIssuer issuer;
    private final List<Seen> seen = new CopyOnWriteArrayList<>();
    private volatile boolean wantsBearer;

    ConfluenceFiles(ConfluenceSite site, AtlassianIssuer issuer) {
        this.site = site;
        this.issuer = issuer;
    }

    /**
     * The requests the file host got, in order.
     *
     * @return the requests
     */
    public List<Seen> seen() {
        return List.copyOf(seen);
    }

    /**
     * Makes the host want a bearer token the issuer gave, or no token.
     *
     * @param value {@code true} to want one
     */
    public void wantsBearer(boolean value) {
        this.wantsBearer = value;
    }

    /**
     * The file host's origin.
     *
     * @return the origin
     */
    @Override
    public List<String> origins() {
        return List.of(ConfluenceSite.FILE_HOST);
    }

    @Override
    public void serve(SourceExchange exchange) throws IOException {
        String target = exchange.target();
        int question = target.indexOf('?');
        String path = question < 0 ? target : target.substring(0, question);
        String query = question < 0 ? "" : target.substring(question + 1);
        String authorization = Exchanges.header(exchange, "Authorization");
        int status = answer(exchange, exchange.method(), path, query, authorization);
        seen.add(new Seen(exchange.method(), target, authorization, status));
    }

    private int answer(SourceExchange exchange, String method, String path, String query, String authorization)
            throws IOException {
        if (!"GET".equals(method)) {
            return Exchanges.send(exchange, 405, Documents.TEXT, "", Map.of());
        }
        if (wantsBearer && !issuer.gave(authorization)) {
            return Exchanges.send(exchange, 401, Documents.TEXT, "", Map.of());
        }
        String[] segments = path.startsWith("/media/") ? path.substring("/media/".length()).split("/") : new String[0];
        Attachment attachment = segments.length == 2 ? site.attachmentByFile(segments[0]) : null;
        Long version = segments.length == 2 ? Documents.number(segments[1]) : null;
        if (attachment == null || version == null || version < 1 || version > attachment.versionNumber) {
            return Exchanges.send(exchange, 404, Documents.TEXT, "", Map.of());
        }
        String token = Documents.first(Documents.query(query), "token");
        if (!ConfluenceSite.fileToken(attachment.id, version.intValue()).equals(token)) {
            return Exchanges.send(exchange, 403, Documents.TEXT, "", Map.of());
        }
        return Exchanges.send(exchange, 200, attachment.mediaType, ConfluenceSite.bytes(attachment, version.intValue()),
                Map.of());
    }
}
