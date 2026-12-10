package io.descoped.dc.testkit.contract;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * The source a {@link FetcherContract} fetches from: two origins on this machine, and a folder with the same documents
 * as files. Its origin answers {@code /page.json} with {@link #PAGE}, {@code /slow} after a minute,
 * {@code /redirect} with a redirect to the other origin, and {@code /fail} by closing the connection without an
 * answer, and a browser session's pages: {@code /session/login} with {@link #SESSION_LOGIN}, whose script copies what
 * is typed into its field into the page, and {@code /session/next} with {@link #SESSION_NEXT}; the other origin answers
 * {@code /landing}. Each origin keeps the requests it got.
 */
public final class ContractSite implements AutoCloseable {

    /**
     * The document the site answers with.
     */
    public static final byte[] PAGE = "{\"page\": \"the contract's page\", \"items\": [1, 2, 3]}"
            .getBytes(StandardCharsets.UTF_8);

    /**
     * The content type of the document.
     */
    public static final String PAGE_TYPE = "application/json";

    /**
     * The login page of a browser session, at {@code /session/login}: a field {@code #contract-field}, whose script
     * copies what is typed into it into the page, an element {@code #copy}, as a script of a login page may.
     */
    public static final String SESSION_LOGIN = """
            <!DOCTYPE html><html><head><title>login</title></head><body>
            <input id="contract-field" type="password">
            <script>
              const field = document.getElementById('contract-field');
              field.addEventListener('input', () => {
                const copy = document.createElement('p');
                copy.id = 'copy';
                copy.setAttribute('data-copy', field.value);
                copy.textContent = field.value;
                document.body.appendChild(copy);
              });
            </script></body></html>""";

    /**
     * The state of the login's request a browser session catches the redirect of.
     */
    public static final String SESSION_STATE = "contract-state_0123456789";

    /**
     * An issuer's page of a browser session, at {@code /session/issuer}: a link {@code #approve} to the redirect,
     * {@code /session/callback}, with a code and {@link #SESSION_STATE}.
     */
    public static final String SESSION_ISSUER = """
            <!DOCTYPE html><html><head><title>issuer</title></head><body>
            <a id="approve" href="/session/callback?code=contract-code&state=%s">Approve</a>
            </body></html>""".formatted(SESSION_STATE);

    /**
     * The page a browser session goes to after its login, at {@code /session/next}.
     */
    public static final String SESSION_NEXT = """
            <!DOCTYPE html><html><head><title>next</title></head><body><p id="next">next</p></body></html>""";

    private static final long SLOW_SECONDS = 60;
    private static final String HTML = "text/html; charset=utf-8";

    private final ExecutorService handlers = Executors.newCachedThreadPool();
    private final HttpServer origin;
    private final HttpServer other;
    private final Path folder;
    private final List<Received> received = Collections.synchronizedList(new ArrayList<>());

    /**
     * A request one of the origins got.
     *
     * @param origin  {@code origin} or {@code other}
     * @param path    the path of its URL
     * @param headers its headers, by their names in lower case
     */
    public record Received(String origin, String path, Map<String, List<String>> headers) {
    }

    // a folder only its owner can read, write or list: made so in one step where the file system has POSIX
    // permissions; elsewhere (Windows) the user's own temporary folder, which only that user may open, holds it
    @SuppressWarnings("java:S5443") // the folder without POSIX permissions is in the user's own temporary folder
    private static Path ownersOnly() throws IOException {
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            return Files.createTempDirectory("dc-contract-site-",
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        }
        return Files.createTempDirectory("dc-contract-site-");
    }

    private ContractSite() throws IOException {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        origin = HttpServer.create(new InetSocketAddress(loopback, 0), 0);
        other = HttpServer.create(new InetSocketAddress(loopback, 0), 0);
        origin.setExecutor(handlers);
        other.setExecutor(handlers);
        origin.createContext("/", exchange -> answer("origin", exchange));
        other.createContext("/", exchange -> answer("other", exchange));
        folder = ownersOnly();
        Files.write(folder.resolve("page.json"), PAGE);
        origin.start();
        other.start();
    }

    /**
     * Starts the site.
     *
     * @return the site, to close when the test is done
     */
    public static ContractSite start() {
        try {
            return new ContractSite();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * A URL of the site's origin.
     *
     * @param path the path, from {@code /}
     * @return the URL
     */
    public URI url(String path) {
        return url(origin, path);
    }

    /**
     * A URL of the other origin, which only a redirect leads to.
     *
     * @param path the path, from {@code /}
     * @return the URL
     */
    public URI otherUrl(String path) {
        return url(other, path);
    }

    /**
     * The folder that holds the site's documents as files, by their paths: {@code page.json}.
     *
     * @return the folder
     */
    public Path folder() {
        return folder;
    }

    /**
     * The requests the origins got, in the order they came.
     *
     * @return a copy of the requests
     */
    public List<Received> received() {
        synchronized (received) {
            return List.copyOf(received);
        }
    }

    private static URI url(HttpServer server, String path) {
        InetSocketAddress address = server.getAddress();
        return URI.create("http://" + address.getHostString() + ":" + address.getPort() + path);
    }

    private void answer(String name, HttpExchange exchange) throws IOException {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        exchange.getRequestHeaders().forEach((header, values) ->
                headers.put(header.toLowerCase(Locale.ROOT), List.copyOf(values)));
        String path = exchange.getRequestURI().getPath();
        received.add(new Received(name, path, headers));
        try (InputStream body = exchange.getRequestBody()) {
            body.readAllBytes();
        }
        switch (name + path) {
            case "origin/page.json" -> {
                exchange.getResponseHeaders().add("Content-Type", PAGE_TYPE);
                send(exchange, 200, PAGE);
            }
            case "origin/slow" -> {
                try {
                    TimeUnit.SECONDS.sleep(SLOW_SECONDS);
                    send(exchange, 200, PAGE);
                } catch (InterruptedException _) {
                    Thread.currentThread().interrupt();
                    exchange.close();
                }
            }
            case "origin/redirect" -> {
                exchange.getResponseHeaders().add("Location", otherUrl("/landing").toString());
                send(exchange, 302, new byte[0]);
            }
            case "origin/fail" -> exchange.close();
            case "origin/session/login" -> {
                exchange.getResponseHeaders().add("Content-Type", HTML);
                send(exchange, 200, SESSION_LOGIN.getBytes(StandardCharsets.UTF_8));
            }
            case "origin/session/issuer" -> {
                exchange.getResponseHeaders().add("Content-Type", HTML);
                send(exchange, 200, SESSION_ISSUER.getBytes(StandardCharsets.UTF_8));
            }
            case "origin/session/callback" -> {
                exchange.getResponseHeaders().add("Content-Type", "text/plain");
                send(exchange, 200, new byte[0]);
            }
            case "origin/session/next" -> {
                exchange.getResponseHeaders().add("Content-Type", HTML);
                send(exchange, 200, SESSION_NEXT.getBytes(StandardCharsets.UTF_8));
            }
            case "other/landing" -> {
                exchange.getResponseHeaders().add("Content-Type", "text/plain");
                send(exchange, 200, "landed".getBytes(StandardCharsets.UTF_8));
            }
            default -> send(exchange, 404, new byte[0]);
        }
    }

    private static void send(HttpExchange exchange, int status, byte[] body) throws IOException {
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            exchange.getResponseBody().write(body);
        }
        exchange.close();
    }

    /**
     * Stops both origins, ends the answers still held, and deletes the folder.
     */
    @Override
    public void close() {
        origin.stop(0);
        other.stop(0);
        handlers.shutdownNow();
        try (Stream<Path> files = Files.walk(folder)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(file);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
