package io.descoped.dc.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The image's command that checks specification files: what it prints on each stream, and its exit status.
 */
class CheckSpecificationsTest {

    static final String SECRET = "s3cr3t-T0KEN-4711";
    // a valid example, and the wrong specification CI checks in the images too
    static final String VALID = repository().resolve("examples/specs/enhetsregisteret-test-spec.json").toString();
    static final String WRONG = "src/test/resources/check/wrong-expression.json";

    @TempDir
    Path dir;

    // the repository root: the nearest directory above the working directory that has examples/specs
    static Path repository() {
        for (Path path = Path.of("").toAbsolutePath(); path != null; path = path.getParent()) {
            if (Files.isDirectory(path.resolve("examples").resolve("specs"))) {
                return path;
            }
        }
        throw new IllegalStateException("examples/specs not found above " + Path.of("").toAbsolutePath());
    }

    // what a check printed on each stream, and its status
    record Run(int status, String out, String err) {
        List<String> lines() {
            return out.isEmpty() ? List.of() : List.of(out.split("\n"));
        }
    }

    static Run check(String... paths) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int status;
        try (PrintStream outStream = new PrintStream(out, true, StandardCharsets.UTF_8);
             PrintStream errStream = new PrintStream(err, true, StandardCharsets.UTF_8)) {
            status = CheckSpecifications.check(List.of(paths), outStream, errStream);
        }
        return new Run(status, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    Path file(String name, String content) throws IOException {
        return Files.writeString(dir.resolve(name), content);
    }

    @Test
    void thatAValidExampleIsValid() {
        Run run = check(VALID);

        assertEquals(CheckSpecifications.VALID, run.status(), run::toString);
        assertEquals(List.of(VALID + ": valid"), run.lines());
        assertEquals("", run.err());
    }

    @Test
    void thatAWrongExpressionIsOneLineWithThePathFirst() {
        Run run = check(WRONG);

        assertEquals(CheckSpecifications.INVALID, run.status(), run::toString);
        assertEquals(1, run.lines().size(), run::toString);
        assertTrue(run.lines().getFirst().startsWith(WRONG + ": ERROR expression.syntax list (url) ["), run::toString);
        assertEquals("", run.err());
    }

    // the line says what kind of problem the file has and where, never what the file holds
    @Test
    void thatAnUnreadableFileIsOneDiagnosticThatDoesNotShowTheFile() throws IOException {
        String broken = file("broken.json", "{\"type\":\"Specification\",\"id\":\"broken\",\"functions\":"
                + "{\"list\":{\"type\":\"Get\",\"id\":\"list\",\"headers\":{\"Authorization\":[\"Bearer " + SECRET
                + "\"]").toString();

        Run run = check(broken);

        assertEquals(CheckSpecifications.INVALID, run.status(), run::toString);
        assertEquals(1, run.lines().size(), run::toString);
        assertTrue(run.lines().getFirst().startsWith(broken + ": ERROR specification.unreadable (specification): "),
                run::toString);
        assertFalse(run.out().contains(SECRET), run::toString);
        assertFalse(run.err().contains(SECRET), run::toString);
    }

    @Test
    void thatEachFileIsCheckedInOrderAndOneErrorFailsTheCall() {
        Run run = check(VALID, WRONG);

        assertEquals(CheckSpecifications.INVALID, run.status(), run::toString);
        assertEquals(2, run.lines().size(), run::toString);
        assertEquals(VALID + ": valid", run.lines().get(0));
        assertTrue(run.lines().get(1).startsWith(WRONG + ": ERROR expression.syntax "), run::toString);
    }

    @Test
    void thatNoArgumentIsAWrongCall() {
        Run run = check();

        assertEquals(CheckSpecifications.WRONG_CALL, run.status());
        assertEquals("", run.out());
        assertTrue(run.err().startsWith("Usage: "), run::toString);
        assertEquals(1, run.err().lines().count(), run::toString);
    }

    // no file is checked when one is missing: the call is wrong, and has no result
    @Test
    void thatAMissingFileIsAWrongCall() {
        String missing = dir.resolve("missing.json").toString();

        Run run = check(VALID, missing);

        assertEquals(CheckSpecifications.WRONG_CALL, run.status());
        assertEquals("", run.out());
        assertEquals(missing + ": no such file" + System.lineSeparator(), run.err());
    }

    @Test
    void thatADirectoryIsAWrongCall() {
        Run run = check(dir.toString());

        assertEquals(CheckSpecifications.WRONG_CALL, run.status());
        assertEquals("", run.out());
        assertEquals(dir + ": not a file" + System.lineSeparator(), run.err());
    }

    // a failure of the check itself has a status of its own and shows the kind of failure only: an exception's
    // message may hold text of the file
    @Test
    void thatAFailedCheckIsNotAnInvalidFile() throws IOException {
        Path first = file("first.json", "{}");
        Path second = file("second.json", "{}");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int status;
        try (PrintStream outStream = new PrintStream(out, true, StandardCharsets.UTF_8);
             PrintStream errStream = new PrintStream(err, true, StandardCharsets.UTF_8)) {
            status = CheckSpecifications.check(List.of(first.toString(), second.toString()), outStream, errStream, text -> {
                throw new IllegalStateException("holds " + SECRET);
            });
        }

        assertEquals(CheckSpecifications.FAILED, status);
        assertEquals("", out.toString(StandardCharsets.UTF_8));
        assertEquals(first + ": the check failed: java.lang.IllegalStateException" + System.lineSeparator(), err.toString(StandardCharsets.UTF_8));
    }

    // a control character of the file that a message shows is printed as text, so that a terminal does not obey it
    // and each diagnostic stays one line
    @Test
    void thatAControlCharacterInAMessageIsPrintedAsText() throws IOException {
        String escape = String.valueOf((char) 0x1b);
        String lineSeparator = String.valueOf((char) 0x2028);
        // written as JSON escapes: the reader makes the characters of them
        Path wrong = file("control.json", Files.readString(Path.of(WRONG)).replace("${}", "${a \\u001b[2J\\u2028 +}"));

        Run run = check(wrong.toString());

        assertEquals(CheckSpecifications.INVALID, run.status());
        assertEquals(1, run.lines().size(), run::out);
        assertTrue(run.out().contains("\\u001b[2J\\u2028"), run::out);
        assertFalse(run.out().contains(escape) || run.out().contains(lineSeparator), run::out);
    }

    // the command as the image runs it, in a JVM of its own: an empty environment, a working directory of its own and
    // no configuration. It starts no server (it ends), writes nothing (no log file) and prints the result alone
    @Test
    void thatTheMainNeedsNoEnvironmentAndPrintsOnlyTheResult() throws IOException, InterruptedException {
        Path work = Files.createDirectory(dir.resolve("work"));
        Path out = dir.resolve("out.txt");
        Path err = dir.resolve("err.txt");
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "--add-modules", "ALL-MODULE-PATH",
                "--module-path", System.getProperty("jdk.module.path"),
                "--class-path", System.getProperty("java.class.path"),
                "--module", "io.descoped.dc.server/" + CheckSpecifications.class.getName(),
                VALID));
        ProcessBuilder builder = new ProcessBuilder(command).directory(work.toFile())
                .redirectOutput(out.toFile()).redirectError(err.toFile());
        builder.environment().clear();

        Process process = builder.start();
        assertTrue(process.waitFor(60, TimeUnit.SECONDS), "the check did not end");

        String printed = Files.readString(out);
        String errors = Files.readString(err);
        assertEquals(CheckSpecifications.VALID, process.exitValue(), () -> printed + errors);
        assertEquals(VALID + ": valid" + System.lineSeparator(), printed);
        assertEquals("", errors, "the check's log configuration was not used, or something was logged");
        try (Stream<Path> written = Files.list(work)) {
            assertEquals(List.of(), written.toList(), "the check wrote a file");
        }
    }
}
