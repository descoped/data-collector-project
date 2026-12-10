package io.descoped.dc.collectors.confluence;

import io.descoped.dc.collectors.confluence.ConfluenceSite.Attachment;
import io.descoped.dc.test.simulator.Documents;
import io.descoped.dc.test.simulator.SimulatedSource;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The file host an attachment's download is redirected to, {@value ConfluenceSite#FILE_HOST}. Atlassian's files do not
 * say where the redirect leads, so this host is made up: it serves {@code GET /media/<fileId>/<version>?token=<token>}
 * with the bytes of that version and its media type, and answers 403 when the token of the URL is not the one the
 * redirect gave. It wants no {@code Authorization}, and keeps what each request carried, so that a test can show that a
 * bearer token never came. For the case the documentation does not settle, a test can make the host want the
 * gateway's bearer token ({@link #wantsBearer}), and it then answers 401 to a request without one.
 */
public final class ConfluenceFiles implements SimulatedSource {

    /**
     * The source's name, its path under {@code /simulated}.
     */
    public static final String NAME = "atlassian-files";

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
     * The requests since the last {@link #reset}, in order.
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
     * Forgets the requests and wants no token.
     */
    public void reset() {
        seen.clear();
        wantsBearer = false;
    }

    @Override
    public void handle(HttpServerExchange exchange, String path) throws IOException {
        String query = exchange.getQueryString();
        String authorization = exchange.getRequestHeaders().getFirst(Headers.AUTHORIZATION);
        int status = answer(exchange, path, query, authorization);
        seen.add(new Seen(exchange.getRequestMethod().toString(), path + (query.isEmpty() ? "" : "?" + query), authorization, status));
    }

    private int answer(HttpServerExchange exchange, String path, String query, String authorization) {
        if (!"GET".equals(exchange.getRequestMethod().toString())) {
            Documents.send(exchange, 405, Documents.TEXT, "");
            return 405;
        }
        if (wantsBearer && (authorization == null || !authorization.startsWith("Bearer ")
                || !issuer.issuedToken(authorization.substring("Bearer ".length()).trim()))) {
            Documents.send(exchange, 401, Documents.TEXT, "");
            return 401;
        }
        String[] segments = path.startsWith("/media/") ? path.substring("/media/".length()).split("/") : new String[0];
        Attachment attachment = segments.length == 2 ? site.attachmentByFile(segments[0]) : null;
        Long version = segments.length == 2 ? Documents.number(segments[1]) : null;
        if (attachment == null || version == null || version < 1 || version > attachment.versionNumber) {
            Documents.send(exchange, 404, Documents.TEXT, "");
            return 404;
        }
        String token = Documents.first(Documents.query(query), "token");
        if (!ConfluenceSite.fileToken(attachment.id, version.intValue()).equals(token)) {
            Documents.send(exchange, 403, Documents.TEXT, "");
            return 403;
        }
        Documents.send(exchange, 200, attachment.mediaType,
                new String(ConfluenceSite.bytes(attachment, version.intValue()), StandardCharsets.UTF_8));
        return 200;
    }
}
