package io.descoped.dc.test.contract;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.File;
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
 * answer; the other origin answers {@code /landing}. Each origin keeps the requests it got.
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

    private static final long SLOW_SECONDS = 60;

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

    // a folder only its owner can read, write or list, where the file system says who may
    private static Path ownersOnly() throws IOException {
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            return Files.createTempDirectory("dc-contract-site-",
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        }
        Path folder = Files.createTempDirectory("dc-contract-site-");
        File file = folder.toFile();
        boolean owner = file.setReadable(false, false) & file.setReadable(true, true)
                & file.setWritable(false, false) & file.setWritable(true, true)
                & file.setExecutable(false, false) & file.setExecutable(true, true);
        if (!owner) {
            throw new IOException("The contract's site cannot make its folder its owner's only");
        }
        return folder;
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
