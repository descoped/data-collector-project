package io.descoped.dc.fetcher.browser;

import java.util.Arrays;
import java.util.List;

/**
 * When a page is taken: at a lifecycle event of its document, as the browser tells it ({@code Page.lifecycleEvent}).
 */
enum Wait {

    /**
     * When the document is parsed, {@code DOMContentLoaded}.
     */
    DOMCONTENTLOADED("domcontentloaded", "DOMContentLoaded"),
    /**
     * When the document and what it loads are loaded, {@code load}.
     */
    LOAD("load", "load"),
    /**
     * When no request of the page has been open for half a second, {@code networkIdle}.
     */
    NETWORKIDLE("networkidle", "networkIdle");

    private final String written;
    private final String event;

    Wait(String written, String event) {
        this.written = written;
        this.event = event;
    }

    /**
     * The wait a text writes.
     *
     * @param written the text, or {@code null} for the default
     * @return the wait, {@link #NETWORKIDLE} for {@code null}, or {@code null} when it is no wait
     */
    static Wait of(String written) {
        if (written == null) {
            return NETWORKIDLE;
        }
        return Arrays.stream(values()).filter(wait -> wait.written.equals(written)).findFirst().orElse(null);
    }

    /**
     * The waits as a text writes them.
     *
     * @return the names
     */
    static List<String> names() {
        return Arrays.stream(values()).map(wait -> wait.written).toList();
    }

    /**
     * The wait as a text writes it.
     *
     * @return the name
     */
    String written() {
        return written;
    }

    /**
     * The name of the lifecycle event the browser tells.
     *
     * @return the name
     */
    String event() {
        return event;
    }
}
