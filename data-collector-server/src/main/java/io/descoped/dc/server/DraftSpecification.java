package io.descoped.dc.server;

import io.descoped.dc.api.draft.ApiDocument;
import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.api.draft.ApiDocumentReader;
import io.descoped.dc.api.internal.PluginException;
import io.descoped.dc.api.internal.Providers;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.dsl.model.PrintResult;
import io.descoped.dc.dsl.model.SpecificationPrinter;
import io.descoped.dc.dsl.model.draft.Draft;
import io.descoped.dc.dsl.model.draft.DraftChoices;
import io.descoped.dc.dsl.model.draft.SpecificationDrafts;
import io.descoped.dc.server.plugins.Plugins;
import io.descoped.dc.server.specification.SpecificationBody;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Drafts a specification from an API document, for a person to review: the image's third command, beside
 * {@link Server} and {@link CheckSpecifications}. A reader of the document's format, a plug-in of the plug-in API
 * ({@link ApiDocumentReader}), reads the outline of the resources the person names; dc drafts the specification with
 * a comment wherever the document is silent on what a collection needs, prints it, reads the text back and checks it
 * as {@code POST /specifications/validate} checks a body ({@link SpecificationBody#check(String, String)}).
 *
 * <pre>
 * DraftSpecification &lt;document&gt; [--service &lt;url&gt;] [--resource &lt;path&gt;]... [--id &lt;ID&gt;] [--topic &lt;topic&gt;]
 *                    [--reader &lt;name&gt;]
 * </pre>
 *
 * <p>The text goes to standard output, alone; the draft's warnings and the check's diagnostics go to standard error,
 * one a line, the document's path first. Without {@code --resource} it drafts nothing and prints the resources the
 * document has, one a line. The reader is the one that knows the document by its first bytes, or the one
 * {@code --reader} names. The exit status is the check's: {@value CheckSpecifications#VALID} when the draft has no
 * error, {@value CheckSpecifications#INVALID} when the check finds one, or the reader refuses the document or a
 * resource, {@value CheckSpecifications#WRONG_CALL} for a wrong call (no document, a file that cannot be read, an
 * unknown option, no reader or more than one for the document, a plug-in that cannot be installed), and
 * {@value CheckSpecifications#FAILED} when the draft itself failed. It installs the plug-ins the server would
 * ({@link Plugins}), which is where its readers come from. It reads the one file it is given and nothing else: it
 * starts no server and opens no port, and no reader fetches what a document names.
 */
public final class DraftSpecification {

    private static final Pattern ID = Pattern.compile("[A-Za-z_][A-Za-z0-9_-]*");
    // the first bytes a reader knows its format by
    private static final int HEAD = 4096;
    private static final String DEFAULT_ID = "DRAFT";

    private DraftSpecification() {
    }

    /**
     * Drafts and exits with the status of {@link #draft(List, PrintStream, PrintStream)}.
     *
     * @param args the document and the options
     */
    @SuppressWarnings("java:S106") // a command: its result is what it prints, on the streams of the process
    public static void main(String[] args) {
        System.setProperty("log4j2.configurationFile", "classpath:" + CheckSpecifications.LOGGING);
        try {
            Plugins.load(Server.configuration()).install();
        } catch (RuntimeException e) {
            System.err.println(e instanceof PluginException ? e.getMessage().replaceAll("\\p{Cntrl}", "?")
                    : "the configuration cannot be read: " + e.getClass().getName());
            System.exit(CheckSpecifications.WRONG_CALL);
        }
        System.exit(draft(List.of(args), System.out, System.err));
    }

    /**
     * Drafts a specification from a document, or lists its resources, with the readers dc has.
     *
     * @param args the document and the options
     * @param out  gets the text of the draft, or the resources
     * @param err  gets the warnings and the diagnostics, or the usage or the reason of a wrong call
     * @return the exit status
     */
    public static int draft(List<String> args, PrintStream out, PrintStream err) {
        return draft(args, out, err, DraftSpecification::readers);
    }

    // the same with the readers to choose from, so that a test can give its own
    static int draft(List<String> args, PrintStream out, PrintStream err, Supplier<List<ApiDocumentReader>> readers) {
        Call call = Call.of(args, err);
        if (call == null) {
            return CheckSpecifications.WRONG_CALL;
        }
        Optional<byte[]> read = read(call.document(), err);
        if (read.isEmpty()) {
            return CheckSpecifications.WRONG_CALL;
        }
        byte[] bytes = read.get();
        List<ApiDocumentReader> found;
        try {
            found = readers.get();
        } catch (ServiceConfigurationError e) {
            err.println("a reader cannot be loaded: " + e.getClass().getName());
            return CheckSpecifications.WRONG_CALL;
        }
        ApiDocumentReader reader = reader(call, bytes, found, err);
        if (reader == null) {
            return CheckSpecifications.WRONG_CALL;
        }
        ApiDocument document;
        try {
            document = new ApiDocument(call.document(), bytes, call.service());
        } catch (IllegalArgumentException e) {
            err.println(call.document() + ": " + e.getMessage());
            return CheckSpecifications.WRONG_CALL;
        }
        try {
            if (call.resources().isEmpty()) {
                reader.resources(document).forEach(out::println);
                out.flush();
                return CheckSpecifications.VALID;
            }
            return draft(call, reader, document, out, err);
        } catch (ApiDocumentException e) {
            err.println(call.document() + ": " + e.getMessage());
            return CheckSpecifications.INVALID;
        } catch (RuntimeException e) {
            // the kind of failure only: its message may hold text of the document
            out.flush();
            err.println(call.document() + ": the draft failed: " + e.getClass().getName());
            return CheckSpecifications.FAILED;
        }
    }

    private static int draft(Call call, ApiDocumentReader reader, ApiDocument document, PrintStream out,
                             PrintStream err) throws ApiDocumentException {
        Draft draft = SpecificationDrafts.draft(reader.read(document, call.resources()),
                new DraftChoices(call.id(), call.topic()));
        PrintResult printed = SpecificationPrinter.print(draft.specification(), SpecificationCheck.language(),
                draft.notes());
        if (printed.hasErrors()) {
            printed.diagnostics().forEach(diagnostic -> err.println(call.document() + ": " + diagnostic));
            return CheckSpecifications.FAILED;
        }
        List<Diagnostic> checked = SpecificationBody.check(call.document(), printed.text()).diagnostics();
        out.print(printed.text());
        out.flush();
        draft.warnings().forEach(warning -> err.println(call.document() + ": " + warning));
        checked.forEach(diagnostic -> err.println(call.document() + ": " + diagnostic));
        return checked.stream().anyMatch(Diagnostic::isError) ? CheckSpecifications.INVALID
                : CheckSpecifications.VALID;
    }

    // the reader --reader names, or the one reader that knows the document by its first bytes
    private static ApiDocumentReader reader(Call call, byte[] bytes, List<ApiDocumentReader> readers,
                                            PrintStream err) {
        List<String> names = readers.stream().map(ApiDocumentReader::name).toList();
        if (call.reader() != null) {
            for (ApiDocumentReader reader : readers) {
                if (reader.name().equals(call.reader())) {
                    return reader;
                }
            }
            err.println("no reader is named " + shown(call.reader()) + "; the readers are " + names);
            return null;
        }
        byte[] head = Arrays.copyOf(bytes, Math.min(bytes.length, HEAD));
        List<ApiDocumentReader> reading = readers.stream().filter(reader -> reader.reads(head)).toList();
        if (reading.size() != 1) {
            err.println(call.document() + ": " + (reading.isEmpty() ? "no reader knows the document" : "more than"
                    + " one reader knows the document") + "; name one with --reader, of " + names
                    + (readers.isEmpty() ? " (a reader is a plug-in: add one to the plug-ins' folder)" : ""));
            return null;
        }
        return reading.getFirst();
    }

    private static List<ApiDocumentReader> readers() {
        return Providers.of(ApiDocumentReader.class).stream().map(ServiceLoader.Provider::get).toList();
    }

    // the bytes of the document, at most one past the bound so that a larger one is told, or none after the reason
    // is printed: the reason names the path, never the content
    private static Optional<byte[]> read(String path, PrintStream err) {
        Path file;
        try {
            file = Path.of(path);
        } catch (InvalidPathException _) {
            err.println(path + ": not a valid path");
            return Optional.empty();
        }
        if (!Files.isRegularFile(file)) {
            err.println(path + (Files.exists(file) ? ": not a file" : ": no such file"));
            return Optional.empty();
        }
        try (InputStream in = Files.newInputStream(file)) {
            byte[] bytes = in.readNBytes(ApiDocument.MOST_BYTES + 1);
            if (bytes.length > ApiDocument.MOST_BYTES) {
                err.println(path + ": larger than " + ApiDocument.MOST_BYTES + " bytes");
                return Optional.empty();
            }
            return Optional.of(bytes);
        } catch (IOException | SecurityException _) {
            err.println(path + ": cannot be read");
            return Optional.empty();
        }
    }

    // a value of the call as it is printed back: a character that does not show is ?
    private static String shown(String value) {
        return value.replaceAll("\\p{Cntrl}", "?");
    }

    // a call of the command: the document and its options
    private record Call(String document, String service, List<String> resources, String id, String topic,
                       String reader) {

        private static final String USAGE = "Usage: DraftSpecification <document> [--service <url>]"
                + " [--resource <path>]... [--id <ID>] [--topic <topic>] [--reader <name>] (drafts a specification"
                + " from an API document; without --resource, lists the document's resources)";

        static Call of(List<String> args, PrintStream err) {
            String document = null;
            String service = null;
            String id = DEFAULT_ID;
            String topic = null;
            String reader = null;
            List<String> resources = new ArrayList<>();
            Iterator<String> given = args.iterator();
            while (given.hasNext()) {
                String arg = given.next();
                if (!arg.startsWith("--")) {
                    if (document != null) {
                        err.println(USAGE);
                        return null;
                    }
                    document = arg;
                    continue;
                }
                if (!given.hasNext()) {
                    err.println(shown(arg) + " needs a value; " + USAGE);
                    return null;
                }
                String value = given.next();
                switch (arg) {
                    case "--service" -> service = value;
                    case "--resource" -> resources.add(value);
                    case "--id" -> id = value;
                    case "--topic" -> topic = value;
                    case "--reader" -> reader = value;
                    default -> {
                        err.println("unknown option " + shown(arg) + "; " + USAGE);
                        return null;
                    }
                }
            }
            if (document == null) {
                err.println(USAGE);
                return null;
            }
            if (!ID.matcher(id).matches()) {
                err.println("--id is a name: an ASCII letter or _, then ASCII letters, digits, _ and -");
                return null;
            }
            if (topic != null && topic.isBlank()) {
                err.println("--topic is blank");
                return null;
            }
            return new Call(document, service, List.copyOf(resources), id, topic, reader);
        }
    }
}
