package io.descoped.dc.collectors.graph;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * What the tests of the collector share: the origin of Microsoft Graph and the texts of the collector's
 * specifications, as the server takes them.
 */
public final class Graph {

    /** The origin of Microsoft Graph. */
    public static final String ORIGIN = "https://graph.microsoft.com";

    private Graph() {
    }

    /**
     * The text of a specification of the collector.
     *
     * @param name its name, without {@code -spec.dc}, such as {@code drive-delta}
     * @return the text
     */
    public static String spec(String name) {
        try {
            return Files.readString(Path.of("specs").resolve(name + "-spec.dc"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
