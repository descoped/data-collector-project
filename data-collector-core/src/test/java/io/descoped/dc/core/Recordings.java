package io.descoped.dc.core;

import io.descoped.dc.testkit.simulator.RecordedSource;
import io.descoped.dc.testkit.simulator.SourceHost;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * The recordings of real answers a test runs against (the kit's {@link RecordedSource}), each a folder of
 * {@code src/test/resources/recorded}, served on a host of the test's own under its name and closed with it. A worker
 * the test builds itself is sent there by the host mapping of each ({@link #mapping}).
 */
final class Recordings implements AutoCloseable {

    static final Path FOLDER = Path.of("src/test/resources/recorded");

    private final SourceHost host = SourceHost.start();
    private final Map<String, RecordedSource> byName = new LinkedHashMap<>();

    /**
     * Reads the recordings and serves each under its name.
     *
     * @param names the recordings, each a folder of {@link #FOLDER}
     */
    Recordings(String... names) {
        try {
            for (String name : names) {
                RecordedSource recording = RecordedSource.of(FOLDER.resolve(name));
                host.serve(name, recording);
                byName.put(name, recording);
            }
        } catch (RuntimeException e) {
            host.close();
            throw e;
        }
    }

    /**
     * A recording, to read the requests it got and to reset or hold it.
     *
     * @param name the recording's name
     * @return the recording
     */
    RecordedSource get(String name) {
        return Objects.requireNonNull(byName.get(name), name);
    }

    /**
     * The URL a recording is served at.
     *
     * @param name the recording's name
     * @return the URL
     */
    String url(String name) {
        get(name);
        return host.url(name);
    }

    /**
     * One pair of the setting {@code data.collector.http.host-mapping}: an origin, sent to a recording.
     *
     * @param origin the origin, such as {@code https://api.example.test}
     * @param name   the recording's name
     * @return the pair
     */
    String mapping(String origin, String name) {
        get(name);
        return host.mapping(origin, name);
    }

    @Override
    public void close() {
        host.close();
    }
}
