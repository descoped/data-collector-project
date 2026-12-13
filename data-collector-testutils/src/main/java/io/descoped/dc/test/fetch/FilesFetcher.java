package io.descoped.dc.test.fetch;

import io.descoped.dc.api.fetch.BodyTooLargeException;
import io.descoped.dc.api.fetch.FetchRequest;
import io.descoped.dc.api.fetch.Fetched;
import io.descoped.dc.api.fetch.Fetcher;
import io.descoped.dc.api.fetch.FetcherContext;
import io.descoped.dc.api.fetch.FetcherOption;
import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.api.function.ArgumentType;
import io.descoped.dc.api.model.FeatureVersion;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;

/**
 * A test fetcher, {@code files 1}: it answers a request from a folder of files, by the path of the request's URL, with
 * a content type by the file's ending and no status. It shows what a deployment's fetcher is: one class and one
 * service line. It is registered where a test wants it, in its test resources, as a deployment registers its own.
 * <pre>
 * uses api 1, jq 1, files 1
 * get page "https://site.example/items.json" {
 *   fetch with files(root = 'src/test/resources/site')
 *   ...
 * }
 * </pre>
 */
public final class FilesFetcher implements FetcherProvider {

    /**
     * The name of the fetcher.
     */
    public static final String NAME = "files";

    /**
     * The option that names the folder.
     */
    public static final String ROOT = "root";

    private static final Map<String, String> TYPES = Map.of(
            "json", "application/json",
            "xml", "application/xml",
            "html", "text/html",
            "txt", "text/plain",
            "csv", "text/csv",
            "pdf", "application/pdf");

    /**
     * Creates the provider, as the service loader does.
     */
    public FilesFetcher() {
        // the fetcher holds nothing until it is opened
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public FeatureVersion version() {
        return FeatureVersion.of(1);
    }

    @Override
    public String meaning() {
        return "Answers a request from a folder of files by the path of its URL, as a sample of a deployment's own"
                + " fetcher.";
    }

    @Override
    public List<FetcherOption> options() {
        return List.of(new FetcherOption(ROOT, ArgumentType.TEXT, "the folder the files are read from", true));
    }

    @Override
    public List<String> check(Map<String, Object> options) {
        if (options.get(ROOT) instanceof String root && !Files.isDirectory(Path.of(root))) {
            return List.of("the option root names no folder");
        }
        return List.of();
    }

    @Override
    public Fetcher open(FetcherContext context) {
        return new Files1(context);
    }

    // the fetcher of a run: it reads the file under the root that the path of the URL names
    private static final class Files1 implements Fetcher {

        private final FetcherContext context;

        Files1(FetcherContext context) {
            this.context = context;
        }

        @Override
        public Fetched fetch(FetchRequest request) throws IOException {
            if (!"GET".equals(request.method())) {
                throw new IOException("The fetcher files reads; it sends nothing");
            }
            if (!(request.options().get(ROOT) instanceof String written)) {
                throw new IOException("The fetcher files is given no root");
            }
            String path = request.url().getPath();
            Path root;
            Path file;
            try {
                // the real paths, so that neither a .. nor a link leads out of the folder
                root = Path.of(written).toRealPath();
                file = root.resolve(path.startsWith("/") ? path.substring(1) : path).toRealPath();
            } catch (IOException _) {
                throw new IOException("The fetcher files has no file for the path of the request");
            }
            if (!file.startsWith(root) || !Files.isRegularFile(file)) {
                throw new IOException("The fetcher files has no file for the path of the request");
            }
            if (Files.size(file) > context.maxBodyBytes()) {
                throw new BodyTooLargeException("The file of the request is over the most of a body");
            }
            String name = file.getFileName().toString();
            String ending = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT)
                    : "";
            String contentType = TYPES.getOrDefault(ending, "application/octet-stream");
            return Fetched.bytes(request.url(), OptionalInt.empty(), Map.of("Content-Type", List.of(contentType)),
                    contentType, Files.readAllBytes(file), Map.of("path", root.relativize(file).toString()));
        }
    }
}
