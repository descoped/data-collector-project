package io.descoped.dc.fetcher.browser;

import java.util.Arrays;
import java.util.List;

/**
 * The browser a text names with the option {@code engine}: Lightpanda renders the pages of a crawl or a request, and
 * Chromium opens the browser session of a journey.
 */
enum Engine {

    /**
     * Lightpanda, the default: a page of a crawl or a request, rendered in a slot of a pool.
     */
    LIGHTPANDA("lightpanda"),
    /**
     * Chromium (headless shell): the browser session of a journey, in a browser of its own, used once.
     */
    CHROMIUM("chromium");

    private final String written;

    Engine(String written) {
        this.written = written;
    }

    /**
     * The engine a text writes.
     *
     * @param written the text, or {@code null} for the default
     * @return the engine, {@link #LIGHTPANDA} for {@code null}, or {@code null} when it is no engine
     */
    static Engine of(String written) {
        if (written == null) {
            return LIGHTPANDA;
        }
        return Arrays.stream(values()).filter(engine -> engine.written.equals(written)).findFirst().orElse(null);
    }

    /**
     * The engines as a text writes them.
     *
     * @return the names
     */
    static List<String> names() {
        return Arrays.stream(values()).map(engine -> engine.written).toList();
    }

    /**
     * The engine as a text writes it.
     *
     * @return the name
     */
    String written() {
        return written;
    }
}
