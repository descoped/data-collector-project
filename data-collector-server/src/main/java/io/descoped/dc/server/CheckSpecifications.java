package io.descoped.dc.server;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.server.plugins.PluginException;
import io.descoped.dc.server.plugins.Plugins;
import io.descoped.dc.server.specification.SpecificationBody;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/**
 * Checks specification files, the text of the specification language, without a server: the image's second
 * command, beside {@link Server}. Each file is checked as {@code POST /specifications/validate} checks a body
 * ({@link SpecificationBody#check(String, String)}, with the path as the file's name), and each diagnostic is printed
 * as one line on standard output, the file's path first, and where the diagnostic is in the file when that is known:
 *
 * <pre>
 * /spec.dc: ERROR function.unknown start (url) at /spec.dc:4:3: ...
 * /spec.dc: valid
 * </pre>
 *
 * <p>The exit status is {@value #VALID} when no file has an error, {@value #INVALID} when one has,
 * {@value #WRONG_CALL} for a wrong call (no file named, a file that does not exist or cannot be read, or a plug-in
 * that cannot be installed), with one line on standard error and nothing on standard output, and {@value #FAILED}
 * when the check itself failed. It installs the plug-ins the server would ({@link Plugins}), whose folder is all it
 * reads the configuration for, so a specification that uses a plug-in's feature is checked as the server checks it.
 * It starts no server and opens no port, topic or connection; what it prints of a file is what the diagnostics'
 * messages show.
 */
public final class CheckSpecifications {

    /**
     * The exit status when no file has an error.
     */
    public static final int VALID = 0;
    /**
     * The exit status when a file has an error, also a mistake of its text.
     */
    public static final int INVALID = 1;
    /**
     * The exit status of a wrong call: no file named, a file that does not exist or cannot be read, or a plug-in that
     * cannot be installed.
     */
    public static final int WRONG_CALL = 2;
    /**
     * The exit status when the check itself failed on a file: a defect of dc, not of the file.
     */
    public static final int FAILED = 3;

    // the logging configuration of the check: standard error only, warnings and errors, no file. The server's
    // configuration (log4j2.xml, or the one JAVA_TOOL_OPTIONS names) writes to standard output, which holds the result
    static final String LOGGING = "log4j2-check.xml";

    // the two characters outside the control range that tools read as the end of a line
    private static final char LINE_SEPARATOR = 0x2028;
    private static final char PARAGRAPH_SEPARATOR = 0x2029;

    private CheckSpecifications() {
    }

    /**
     * Checks the files and exits with the status of {@link #check(List, PrintStream, PrintStream)}.
     *
     * @param args the paths of the specification files
     */
    @SuppressWarnings("java:S106") // a command: its result is what it prints, on the streams of the process
    public static void main(String[] args) {
        System.setProperty("log4j2.configurationFile", "classpath:" + LOGGING);
        try {
            Plugins.load(Server.configuration()).install();
        } catch (RuntimeException e) {
            // a plug-in's refusal says why; of a configuration that cannot be read, the kind of failure only
            System.err.println(e instanceof PluginException ? printable(e.getMessage())
                    : "the configuration cannot be read: " + e.getClass().getName());
            System.exit(WRONG_CALL);
        }
        System.exit(check(List.of(args), System.out, System.err));
    }

    /**
     * Checks the files: reads each one, as UTF-8, and prints its diagnostics, or that it is valid. No file is
     * checked when one cannot be read.
     *
     * @param paths the paths of the specification files, as given
     * @param out   gets the result: one line for each diagnostic, or one that says that a file is valid
     * @param err   gets the usage or the reason of a wrong call
     * @return {@value #VALID}, {@value #INVALID}, {@value #WRONG_CALL} or {@value #FAILED}
     */
    public static int check(List<String> paths, PrintStream out, PrintStream err) {
        return check(paths, out, err, (path, text) -> SpecificationBody.check(path, text).diagnostics());
    }

    // the same with the check to run on a file's path and text, so that a test can make it fail
    static int check(List<String> paths, PrintStream out, PrintStream err,
                     BiFunction<String, String, List<Diagnostic>> check) {
        if (paths.isEmpty()) {
            err.println("Usage: CheckSpecifications <specification file>... (checks each file as PUT /tasks would,"
                    + " without running it)");
            return WRONG_CALL;
        }
        Map<String, String> texts = new LinkedHashMap<>();
        for (String path : paths) {
            String text = read(path, err);
            if (text == null) {
                return WRONG_CALL;
            }
            texts.put(path, text);
        }
        int status = VALID;
        for (Map.Entry<String, String> file : texts.entrySet()) {
            List<Diagnostic> diagnostics;
            try {
                diagnostics = check.apply(file.getKey(), file.getValue());
            } catch (RuntimeException e) {
                // the kind of failure only: its message and stack trace may hold text of the file
                out.flush();
                err.println(file.getKey() + ": the check failed: " + e.getClass().getName());
                return FAILED;
            }
            for (String line : lines(file.getKey(), diagnostics)) {
                out.println(line);
            }
            if (diagnostics.stream().anyMatch(Diagnostic::isError)) {
                status = INVALID;
            }
        }
        out.flush();
        return status;
    }

    // the file's text, or null after the reason is printed: the reason names the path, never the content. A byte
    // that is not UTF-8 is read as U+FFFD, as the server reads a body
    private static String read(String path, PrintStream err) {
        Path file;
        try {
            file = Path.of(path);
        } catch (InvalidPathException _) {
            err.println(path + ": not a valid path");
            return null;
        }
        if (!Files.exists(file)) {
            err.println(path + ": no such file");
            return null;
        }
        if (!Files.isRegularFile(file)) {
            err.println(path + ": not a file");
            return null;
        }
        try {
            return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        } catch (IOException | SecurityException _) {
            err.println(path + ": cannot be read");
            return null;
        }
    }

    // one line for each diagnostic, or one that says the file is valid
    private static List<String> lines(String path, List<Diagnostic> diagnostics) {
        if (diagnostics.isEmpty()) {
            return List.of(path + ": valid");
        }
        List<String> lines = new ArrayList<>();
        for (Diagnostic diagnostic : diagnostics) {
            lines.add(path + ": " + printable(diagnostic.toString()));
        }
        return lines;
    }

    // a message shows text of the file, which may hold a line break (a query is shown whole) or a control character
    // that a terminal obeys: a line break is written as a backslash and n or r, and any other as a backslash, u and
    // its four hex digits, so that each diagnostic is one line of printable text
    private static String printable(String text) {
        StringBuilder printable = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n') {
                printable.append("\\n");
            } else if (c == '\r') {
                printable.append("\\r");
            } else if (Character.isISOControl(c) || c == LINE_SEPARATOR || c == PARAGRAPH_SEPARATOR) {
                printable.append('\\').append(String.format("u%04x", (int) c));
            } else {
                printable.append(c);
            }
        }
        return printable.toString();
    }
}
