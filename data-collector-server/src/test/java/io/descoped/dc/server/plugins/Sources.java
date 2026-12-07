package io.descoped.dc.server.plugins;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The sources of the plug-ins the tests build: a provider of each kind, and the parts a broken one is made of.
 */
final class Sources {

    private Sources() {
    }

    // module-info.java of a plug-in's module, and its sources
    static Map<String, String> module(String name, String body, Map<String, String> sources) {
        Map<String, String> files = new LinkedHashMap<>(sources);
        files.put("module-info.java", "module " + name + " {\n" + body + "\n}\n");
        return files;
    }

    // a library of one class that says its version
    static Path library(Path jar, String version) {
        return PluginJars.jar(jar, module("shared", "exports shared;", Map.of("shared/Library.java", """
                package shared;

                public final class Library {
                    public static String version() {
                        return "%s";
                    }
                }
                """.formatted(version))));
    }

    // a provider of functions of a name, with one function, version(), which gives the Java expression
    static String functionSource(String packageName, String name, String gives, String constructor) {
        return """
                package %s;

                import io.descoped.dc.api.function.FunctionProvider;
                import io.descoped.dc.api.function.ProvidedFunction;
                import io.descoped.dc.api.model.FeatureVersion;

                import java.util.List;
                import java.util.Map;

                public final class Functions implements FunctionProvider {
                    public Functions() {
                        %s
                    }

                    public String name() {
                        return "%s";
                    }

                    public FeatureVersion version() {
                        return FeatureVersion.of(1);
                    }

                    public String meaning() {
                        return "Functions of a test.";
                    }

                    public Map<String, ProvidedFunction> functions() {
                        return Map.of("version", new ProvidedFunction("A text.", List.of(), "text",
                                arguments -> %s));
                    }
                }
                """.formatted(packageName, constructor, name, gives);
    }

    // a jar that gives the provider of functions of a name, from a package and module of that name
    static Path functions(Path jar, String module, String name) {
        return functions(jar, module, name, "\"" + name + "\"", "", "");
    }

    static Path functions(Path jar, String module, String name, String gives, String constructor, String requires,
                          Path... against) {
        return PluginJars.jar(jar, module(module, """
                requires io.descoped.dc.api;
                %s
                provides io.descoped.dc.api.function.FunctionProvider with %s.Functions;
                """.formatted(requires, module), Map.of(module + "/Functions.java",
                functionSource(module, name, gives, constructor))), against);
    }

    // a query language: a text split into its words
    static Path words(Path jar, String module, String name) {
        return PluginJars.jar(jar, module(module, """
                requires io.descoped.dc.api;
                provides io.descoped.dc.api.query.QueryLanguage with %s.Words;
                """.formatted(module), Map.of(module + "/Words.java", """
                package %s;

                import io.descoped.dc.api.model.FeatureVersion;
                import io.descoped.dc.api.query.CompiledQuery;
                import io.descoped.dc.api.query.QueryBinding;
                import io.descoped.dc.api.query.QueryLanguage;

                import java.nio.charset.StandardCharsets;
                import java.util.List;

                public final class Words implements QueryLanguage {
                    public String name() { return "%s"; }
                    public FeatureVersion version() { return FeatureVersion.of(1); }
                    public String title() { return "Words query"; }
                    public String meaning() { return "The words of a text."; }
                    public String gives() { return "Each word is an item; as a value, the text."; }
                    public boolean readsInput() { return false; }
                    public boolean takesBindings() { return false; }
                    public boolean splits() { return true; }

                    public CompiledQuery compile(String text) {
                        return new CompiledQuery() {
                            public List<?> split(Object document, List<QueryBinding> bindings) {
                                return List.of(((String) document).strip().split(" "));
                            }

                            public Object value(Object document, List<QueryBinding> bindings) {
                                return document;
                            }
                        };
                    }

                    public boolean isItem(Object document) { return document instanceof String; }
                    public Object parse(byte[] bytes) { return new String(bytes, StandardCharsets.UTF_8); }
                    public byte[] serialize(Object item) { return item.toString().getBytes(StandardCharsets.UTF_8); }
                    public String contentType() { return "text/plain"; }
                }
                """.formatted(module, name))));
    }

    // what writes a file of what happened, where a test's server is told to with the system property probe.dir
    private static final String MARKS = """
            package probe.marks;

            import java.io.IOException;
            import java.io.UncheckedIOException;
            import java.nio.file.Files;
            import java.nio.file.Path;
            import java.nio.file.StandardCopyOption;

            public final class Marks {
                public static void write(String name, String text) {
                    String directory = System.getProperty("probe.dir");
                    if (directory == null) {
                        return;
                    }
                    try {
                        Path written = Files.writeString(Path.of(directory, name + ".part"), text);
                        Files.move(written, Path.of(directory, name), StandardCopyOption.ATOMIC_MOVE);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }
            }
            """;

    /**
     * A plug-in that gives one provider of each kind but a query language and functions: a signer {@code mark}, a
     * fetcher {@code canned}, a content store and a store of host state {@code probe}, each of which refuses to open
     * and says so, a processor {@code probe} and an engine observer.
     */
    static Path everyOtherKind(Path jar) {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("probe/marks/Marks.java", MARKS);
        sources.put("probe/Signers.java", """
                package probe;

                import io.descoped.dc.api.model.FeatureVersion;
                import io.descoped.dc.api.signing.ProvidedSigner;
                import io.descoped.dc.api.signing.SignerProvider;

                import java.util.List;
                import java.util.Map;

                public final class Signers implements SignerProvider {
                    public String name() { return "mark"; }
                    public FeatureVersion version() { return FeatureVersion.of(1); }
                    public String meaning() { return "Marks a request."; }

                    public Map<String, ProvidedSigner> signers() {
                        return Map.of("header", new ProvidedSigner("Adds a header.", List.of(), List.of("x-mark"),
                                (request, arguments) -> Map.of("x-mark", "signed")));
                    }
                }
                """);
        sources.put("probe/Canned.java", """
                package probe;

                import io.descoped.dc.api.fetch.Fetched;
                import io.descoped.dc.api.fetch.Fetcher;
                import io.descoped.dc.api.fetch.FetcherContext;
                import io.descoped.dc.api.fetch.FetcherOption;
                import io.descoped.dc.api.fetch.FetcherProvider;
                import io.descoped.dc.api.model.FeatureVersion;

                import java.nio.charset.StandardCharsets;
                import java.util.List;
                import java.util.Map;
                import java.util.OptionalInt;

                public final class Canned implements FetcherProvider {
                    public String name() { return "canned"; }
                    public FeatureVersion version() { return FeatureVersion.of(1); }
                    public String meaning() { return "Gives one body."; }
                    public List<FetcherOption> options() { return List.of(); }

                    public Fetcher open(FetcherContext context) {
                        return request -> Fetched.bytes(request.url(), OptionalInt.of(200), Map.of(), "text/plain",
                                "from-the-fetcher".getBytes(StandardCharsets.UTF_8), Map.of());
                    }
                }
                """);
        sources.put("probe/ContentStores.java", """
                package probe;

                import io.descoped.dc.api.content.ContentStore;
                import io.descoped.dc.api.content.ContentStoreInitializer;

                import java.util.Map;

                public final class ContentStores implements ContentStoreInitializer {
                    public String name() { return "probe"; }

                    public ContentStore initialize(Map<String, String> configuration) {
                        throw new IllegalStateException("the content store of the plug-in was opened");
                    }
                }
                """);
        sources.put("probe/HostStateStores.java", """
                package probe;

                import io.descoped.dc.api.limits.HostStateStore;
                import io.descoped.dc.api.limits.HostStateStoreInitializer;

                import java.util.Map;

                public final class HostStateStores implements HostStateStoreInitializer {
                    public String name() { return "probe"; }

                    public HostStateStore initialize(Map<String, String> configuration) {
                        throw new IllegalStateException("the store of host state of the plug-in was opened");
                    }
                }
                """);
        sources.put("probe/processor/Processors.java", """
                package probe.processor;

                import io.descoped.dc.api.Processor;
                import io.descoped.dc.api.ProcessorProvider;

                public final class Processors implements ProcessorProvider {
                    public String name() { return "probe"; }
                    public Class<? extends Processor> processorClass() { return Mark.class; }
                }
                """);
        sources.put("probe/processor/Mark.java", """
                package probe.processor;

                import io.descoped.dc.api.Processor;
                import probe.marks.Marks;

                import java.nio.charset.StandardCharsets;
                import java.util.Map;

                public final class Mark implements Processor {
                    public Map<String, Object> process(Input input) {
                        Marks.write("processed", new String(input.body(), StandardCharsets.UTF_8));
                        return Map.of();
                    }
                }
                """);
        sources.put("probe/Observer.java", """
                package probe;

                import io.descoped.dc.api.observer.EngineObserver;
                import io.descoped.dc.api.observer.WorkerEvent;
                import probe.marks.Marks;

                import java.time.Instant;

                public final class Observer implements EngineObserver {
                    @Override
                    public void runEnded(WorkerEvent worker, String status, Instant ended, Throwable failure) {
                        Marks.write("run", status + (failure == null ? "" : " " + failure));
                    }
                }
                """);
        return PluginJars.jar(jar, module("probe", """
                requires io.descoped.dc.api;
                exports probe.processor;
                provides io.descoped.dc.api.signing.SignerProvider with probe.Signers;
                provides io.descoped.dc.api.fetch.FetcherProvider with probe.Canned;
                provides io.descoped.dc.api.content.ContentStoreInitializer with probe.ContentStores;
                provides io.descoped.dc.api.limits.HostStateStoreInitializer with probe.HostStateStores;
                provides io.descoped.dc.api.ProcessorProvider with probe.processor.Processors;
                provides io.descoped.dc.api.observer.EngineObserver with probe.Observer;
                """, sources));
    }
}
