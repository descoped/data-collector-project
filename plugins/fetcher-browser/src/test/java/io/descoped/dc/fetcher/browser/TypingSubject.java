package io.descoped.dc.fetcher.browser;

import io.descoped.dc.api.fetch.Fetcher;
import io.descoped.dc.api.fetch.FetcherContext;
import io.descoped.dc.api.fetch.Session;
import io.descoped.dc.api.fetch.SessionRequest;
import io.descoped.dc.api.fetch.SessionWait;
import io.descoped.dc.testkit.heap.HeapCanary;
import io.descoped.dc.testkit.heap.HeapDump;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static io.descoped.dc.api.fetch.RequestAdmission.UNLIMITED;

/**
 * The subject of {@link ChromiumTest}'s heap canary ({@link HeapCanary}), in a JVM of its own: a login in the real
 * Chromium that types the canary, read from its file into native memory, into a page that copies it everywhere it can,
 * then waits for the copy, sends the form, reads the page it ends on and its cookies, and dumps its heap.
 * Its arguments: the dump, the canary's file, Chromium's endpoint, the egress proxy, the login page, the host of the
 * site, and the page the login ends on.
 */
public final class TypingSubject {

    private TypingSubject() {
    }

    /**
     * Runs the login, and dumps the heap.
     *
     * @param args the arguments
     * @throws Exception when the login fails
     */
    public static void main(String[] args) throws Exception {
        Path dump = Path.of(args[0]);
        Path canary = Path.of(args[1]);
        String host = args[5];
        URI overview = URI.create(args[6]);
        FetcherContext context = new FetcherContext(Duration.ofSeconds(120), "data-collector/chromium-test", 1L << 20,
                url -> host.equals(url.getHost()), UNLIMITED, Map.of(BrowserSettings.CHROMIUM_ENDPOINTS, args[2],
                BrowserSettings.CHROMIUM_EGRESS, args[3]));
        Fetcher fetcher = new BrowserFetcherProvider().open(context);
        try (NativeSecret secret = NativeSecret.read(canary, origin -> host.equals(origin.getHost()));
             Session session = fetcher.session(new SessionRequest(URI.create(args[4]), Map.of("engine",
                     "chromium")))) {
            session.type("#pw", secret);
            require(session.waitFor(new SessionWait.Element("[data-copy]"), Duration.ofSeconds(20)), "the copy");
            session.click("#go");
            require(session.waitFor(new SessionWait.Url(overview), Duration.ofSeconds(20)), "the overview");
            require(session.page().bytes().orElseThrow().length > 0, "the page");
            require(session.cookies(List.of(URI.create(overview.getScheme() + "://" + overview.getRawAuthority())))
                    .size() == 1, "the cookie");
        } finally {
            fetcher.close();
        }
        HeapDump.dump(dump);
    }

    private static void require(boolean met, String what) {
        if (!met) {
            throw new IllegalStateException("The login did not reach " + what);
        }
    }
}
