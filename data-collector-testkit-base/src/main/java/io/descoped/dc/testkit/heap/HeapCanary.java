package io.descoped.dc.testkit.heap;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Proves that a path of dc keeps a secret off the Java heap. A canary, a random value of {@value #LENGTH} letters and
 * digits, is written to a file of its own, a secret as the {@code mounted} provider reads one. A child JVM (the
 * subject) is given the dump file's path and more arguments, reads the canary only through the path under test, and
 * ends with {@link HeapDump#dump(Path)}, which dumps its whole heap, what is unreachable too. The dump is then searched
 * for the canary in every form a copy of it takes: its bytes (a {@code byte[]}, or a {@code String} of Latin-1), UTF-16
 * in either byte order (a {@code char[]}, or a {@code String} of UTF-16), hex, and Base64 at each of its three
 * alignments; fragments of {@value #FRAGMENT} bytes from its start, middle and end, so that a part of a copy is found
 * too. The subject runs in a JVM of its own because this one holds the canary; it gets it from the file alone.
 * <p>
 * The subject runs on the class path of this JVM (its module path too, when it has one, and the place the subject's
 * class was loaded from), with the preview features and native access dc needs. A test proves that the subject did
 * read the canary by what it reached: the browser that got it typed, for one.
 * <p>
 * This is a small harness of dc's own, until safe-buffers publishes its heap canary (its
 * {@code safe-buffers-test-support}), which then replaces it.
 */
public final class HeapCanary {

    /**
     * The length of the canary, in ASCII letters and digits.
     */
    public static final int LENGTH = 48;

    /**
     * The length of a fragment searched for, in bytes.
     */
    public static final int FRAGMENT = 24;

    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Duration LIMIT = Duration.ofMinutes(3);

    private final Path dir;
    private final byte[] canary;
    private final Path file;

    private HeapCanary(Path dir, byte[] canary, Path file) {
        this.dir = dir;
        this.canary = canary;
        this.file = file;
    }

    /**
     * Makes a canary and writes it to a file of the directory, without a line break.
     *
     * @param dir  a directory of the test's own: the canary's file, the dump and the subject's output go there
     * @param name the name of the file, the canary's name as a secret
     * @return the canary
     * @throws IOException when the file cannot be written
     */
    public static HeapCanary create(Path dir, String name) throws IOException {
        byte[] canary = new byte[LENGTH];
        for (int i = 0; i < LENGTH; i++) {
            canary[i] = (byte) ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length()));
        }
        Path file = Files.write(dir.resolve(name), canary);
        return new HeapCanary(dir, canary, file);
    }

    /**
     * The canary, for the test to see where the subject sent it; never given to the subject.
     *
     * @return the canary
     */
    public String value() {
        return new String(canary, StandardCharsets.US_ASCII);
    }

    /**
     * The file that holds the canary.
     *
     * @return the file
     */
    public Path file() {
        return file;
    }

    /**
     * Runs a subject in a child JVM and searches its heap dump. The subject's {@code main} gets the dump file first,
     * then the arguments.
     *
     * @param main      the subject's class, with a {@code main(String[])}
     * @param arguments more arguments
     * @return what happened
     * @throws IOException          when the child cannot be started, or the dump cannot be read
     * @throws InterruptedException when the thread is interrupted while it waits
     */
    public Run run(Class<?> main, String... arguments) throws IOException, InterruptedException {
        long run = System.nanoTime();
        Path dump = dir.resolve("heap-" + run + ".hprof");
        Path log = dir.resolve("subject-" + run + ".log");
        List<String> command = new ArrayList<>();
        command.add(ProcessHandle.current().info().command()
                .orElse(Path.of(System.getProperty("java.home"), "bin", "java").toString()));
        // the coverage agent alone, so what runs in the child counts; no other agent of this JVM
        ManagementFactory.getRuntimeMXBean().getInputArguments().stream()
                .filter(argument -> argument.startsWith("-javaagent:")
                        && argument.substring("-javaagent:".length()).split("=", 2)[0].contains("jacoco"))
                .forEach(command::add);
        command.addAll(List.of("--enable-preview", "--enable-native-access=ALL-UNNAMED", "-Xmx256m",
                "-Djava.io.tmpdir=" + System.getProperty("java.io.tmpdir"), "-XX:-CreateCoredumpOnCrash", "-XX:ErrorFile=" + dir.resolve("hs_err_%p.log"),
                "-cp", classPath(main), main.getName(), dump.toString()));
        command.addAll(Arrays.asList(arguments));
        // the output to a file: a pipe would be read until the child ends, past the limit
        Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        if (!process.waitFor(LIMIT.toMillis(), TimeUnit.MILLISECONDS)) {
            process.destroyForcibly().waitFor();
            throw new AssertionError("The subject did not end within " + LIMIT + ":\n"
                    + Files.readString(log, StandardCharsets.UTF_8));
        }
        String output = Files.readString(log, StandardCharsets.UTF_8);
        List<Finding> findings = Files.exists(dump) ? scan(dump) : List.of();
        Files.deleteIfExists(dump);
        return new Run(process.exitValue(), output, output.contains(HeapDump.DUMPED), findings);
    }

    // the class path of the child: this JVM's, its module path's entries, and where the subject was loaded from
    private static String classPath(Class<?> main) {
        Set<String> entries = new LinkedHashSet<>();
        try {
            entries.add(Path.of(main.getProtectionDomain().getCodeSource().getLocation().toURI()).toString());
        } catch (java.net.URISyntaxException e) {
            throw new IllegalStateException("The subject's class has no place on the disk", e);
        }
        for (String property : List.of("jdk.module.path", "java.class.path")) {
            String value = System.getProperty(property);
            if (value != null && !value.isBlank()) {
                entries.addAll(Arrays.asList(value.split(java.io.File.pathSeparator)));
            }
        }
        return String.join(java.io.File.pathSeparator, entries);
    }

    /**
     * A copy of the canary in the dump.
     *
     * @param form   the form it was found in: {@code ascii}, {@code utf-16le}, {@code utf-16be}, {@code hex} or
     *               {@code base64}
     * @param offset where in the dump
     */
    public record Finding(String form, long offset) {
    }

    /**
     * What a subject did, and what its heap holds.
     *
     * @param exit     the subject's exit value
     * @param output   what it printed
     * @param dumped   whether it dumped its heap
     * @param findings the copies of the canary found in the dump
     */
    public record Run(int exit, String output, boolean dumped, List<Finding> findings) {

        /**
         * Asserts that the subject ended well, dumped its heap, and that its heap holds no copy of the canary.
         *
         * @return this
         * @throws AssertionError if not
         */
        public Run assertClean() {
            assertDumped();
            if (!findings.isEmpty()) {
                throw new AssertionError("The canary is on the heap: " + findings + "\n" + output);
            }
            return this;
        }

        /**
         * Asserts that the subject ended well, dumped its heap, and that its heap holds a copy of the canary in a
         * form: the harness finds what it should.
         *
         * @param form the form
         * @return this
         * @throws AssertionError if not
         */
        public Run assertLeaked(String form) {
            assertDumped();
            if (findings.stream().noneMatch(finding -> finding.form().equals(form))) {
                throw new AssertionError("No copy of the canary in the form " + form + "; found " + findings + "\n"
                        + output);
            }
            return this;
        }

        private void assertDumped() {
            if (exit != 0 || !dumped) {
                throw new AssertionError("The subject failed (exit " + exit + ", dumped " + dumped + "):\n" + output);
            }
        }
    }

    // a form of the canary and a fragment of it
    private record Pattern(String form, byte[] bytes) {
    }

    private List<Finding> scan(Path dump) throws IOException {
        List<Pattern> patterns = new ArrayList<>();
        String text = value();
        fragments(patterns, "ascii", canary, 1);
        fragments(patterns, "utf-16le", text.getBytes(StandardCharsets.UTF_16LE), 2);
        fragments(patterns, "utf-16be", text.getBytes(StandardCharsets.UTF_16BE), 2);
        fragments(patterns, "hex", HexFormat.of().formatHex(canary).getBytes(StandardCharsets.US_ASCII), 1);
        for (int k = 0; k < 3; k++) {
            byte[] encoded = Base64.getEncoder().withoutPadding().encode(Arrays.copyOfRange(canary, k, LENGTH));
            // without its last characters, which depend on what follows the canary
            fragments(patterns, "base64", Arrays.copyOf(encoded, encoded.length - 4), 1);
        }
        List<Finding> findings = new ArrayList<>();
        try (FileChannel channel = FileChannel.open(dump)) {
            long size = channel.size();
            long window = 1L << 30;
            for (long start = 0; start < size; start += window - FRAGMENT) {
                long length = Math.min(window, size - start);
                MappedByteBuffer buffer = channel.map(FileChannel.MapMode.READ_ONLY, start, length);
                search(buffer, start, patterns, findings);
                if (start + length >= size) {
                    break;
                }
            }
        }
        return findings;
    }

    // fragments from the start, the middle and the end of a form, at a multiple of its unit
    private static void fragments(List<Pattern> patterns, String form, byte[] encoded, int unit) {
        Set<Integer> starts = new LinkedHashSet<>(List.of(0, (encoded.length - FRAGMENT) / 2 / unit * unit,
                (encoded.length - FRAGMENT) / unit * unit));
        for (int start : starts) {
            patterns.add(new Pattern(form, Arrays.copyOfRange(encoded, start, start + FRAGMENT)));
        }
    }

    // every place a fragment is at: the first two bytes of each are looked for, then the rest compared
    private static void search(MappedByteBuffer buffer, long base, List<Pattern> patterns, List<Finding> findings) {
        int length = buffer.limit();
        List<List<Pattern>> byFirst = index(patterns);
        for (int i = 0; i + FRAGMENT <= length; i++) {
            for (Pattern pattern : byFirst.get(buffer.get(i) & 0xFF)) {
                if (matches(buffer, i, pattern.bytes())) {
                    Finding finding = new Finding(pattern.form(), base + i);
                    if (!findings.contains(finding)) {
                        findings.add(finding);
                    }
                }
            }
        }
    }

    // the fragments by their first byte
    private static List<List<Pattern>> index(List<Pattern> patterns) {
        List<List<Pattern>> byFirst = new ArrayList<>();
        for (int i = 0; i < 256; i++) {
            byFirst.add(new ArrayList<>());
        }
        for (Pattern pattern : patterns) {
            byFirst.get(pattern.bytes()[0] & 0xFF).add(pattern);
        }
        return byFirst;
    }

    private static boolean matches(MappedByteBuffer buffer, int at, byte[] pattern) {
        for (int k = 0; k < pattern.length; k++) {
            if (buffer.get(at + k) != pattern[k]) {
                return false;
            }
        }
        return true;
    }
}
