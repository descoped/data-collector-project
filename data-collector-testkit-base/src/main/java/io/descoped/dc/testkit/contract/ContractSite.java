package io.descoped.dc.testkit.contract;

import io.descoped.dc.testkit.http.LoopbackServer;

import java.io.IOException;
import java.io.UncheckedIOException;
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
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * The source a {@link FetcherContract} fetches from: two origins on this machine, and a folder with the same documents
 * as files. Its origin answers {@code /page.json} with {@link #PAGE}, {@code /slow} after a minute,
 * {@code /redirect} with a redirect to the other origin, and {@code /fail} by closing the connection without an
 * answer, and a browser session's pages: {@code /session/login} with {@link #SESSION_LOGIN}, whose script copies what
 * is typed into its field into the page, and {@code /session/next} with {@link #SESSION_NEXT}; and a page that asks for
 * a script of its own, {@code /own} with {@link #OWN_PAGE}, and its script {@code /own.js}; the other origin answers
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

    /**
     * A page that asks for a script of the site's origin, {@code /own.js}, at {@code /own}: a fetcher that renders it
     * (a browser) makes a request of its own.
     */
    public static final String OWN_PAGE = """
            <!DOCTYPE html><html><head><title>own</title><script src="/own.js"></script></head><body>
            <p id="own">own</p></body></html>""";

    private static final long SLOW_SECONDS = 60;
    private static final String HTML = "text/html; charset=utf-8";

    private final LoopbackServer origin;
    private final LoopbackServer other;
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
        folder = ownersOnly();
        Files.write(folder.resolve("page.json"), PAGE);
        origin = LoopbackServer.start(exchange -> answer("origin", exchange));
        other = LoopbackServer.start(exchange -> answer("other", exchange));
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

    private static URI url(LoopbackServer server, String path) {
        return URI.create(server.url() + path);
    }

    private void answer(String name, LoopbackServer.Exchange exchange) throws IOException {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        exchange.headers().forEach((header, values) -> headers.put(header.toLowerCase(Locale.ROOT), values));
        String path = URI.create(exchange.target()).getPath();
        received.add(new Received(name, path, headers));
        switch (name + path) {
            case "origin/page.json" -> exchange.answer(200, Map.of("Content-Type", List.of(PAGE_TYPE)), PAGE);
            case "origin/slow" -> {
                try {
                    TimeUnit.SECONDS.sleep(SLOW_SECONDS);
                    exchange.answer(200, Map.of(), PAGE);
                } catch (InterruptedException _) {
                    Thread.currentThread().interrupt();
                    exchange.abort();
                }
            }
            case "origin/redirect" ->
                    exchange.answer(302, Map.of("Location", List.of(otherUrl("/landing").toString())), new byte[0]);
            case "origin/fail" -> exchange.abort();
            case "origin/session/login" -> html(exchange, SESSION_LOGIN);
            case "origin/session/issuer" -> html(exchange, SESSION_ISSUER);
            case "origin/session/callback" ->
                    exchange.answer(200, Map.of("Content-Type", List.of("text/plain")), new byte[0]);
            case "origin/session/next" -> html(exchange, SESSION_NEXT);
            case "origin/own" -> html(exchange, OWN_PAGE);
            case "origin/own.js" -> exchange.answer(200, Map.of("Content-Type", List.of("text/javascript")),
                    "document.title = 'own';".getBytes(StandardCharsets.UTF_8));
            case "other/landing" -> exchange.answer(200, Map.of("Content-Type", List.of("text/plain")),
                    "landed".getBytes(StandardCharsets.UTF_8));
            default -> exchange.answer(404, Map.of(), new byte[0]);
        }
    }

    private static void html(LoopbackServer.Exchange exchange, String page) throws IOException {
        exchange.answer(200, Map.of("Content-Type", List.of(HTML)), page.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Stops both origins, ends the answers still held, and deletes the folder.
     */
    @Override
    public void close() {
        origin.close();
        other.close();
        try (Stream<Path> files = Files.walk(folder)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(file);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
