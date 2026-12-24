package io.descoped.dc.server.specification;

import io.descoped.config.DynamicConfiguration;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

/**
 * The specifications the server keeps: files {@code <name>.dc} in the folder {@value #DIRECTORY} names, so an operator
 * can read, mount, copy and version them. A name is the only part of a request that reaches a path, and it is checked
 * before a path is made of it.
 */
public final class StoredSpecifications {

    /** The setting of the folder of the stored specifications. */
    public static final String DIRECTORY = "data.collector.specifications.directory";

    private static final String SUFFIX = ".dc";
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,99}");
    // the names that are endpoints below /specifications
    private static final Set<String> RESERVED = Set.of("validate", "dry-run", "draft", "format", "outline", "probe");

    private final Path directory;
    // one writer at a time, so that what a precondition was checked against is what is replaced
    private final Lock writing = new ReentrantLock();

    /**
     * A stored specification, as the list gives it.
     *
     * @param name     the name
     * @param bytes    the length of the text in bytes
     * @param modified when the file was last written
     * @param etag     the entity tag: the SHA-256 of the bytes in hex, in double quotes
     */
    public record Entry(String name, long bytes, Instant modified, String etag) {
    }

    /**
     * A stored specification with its text.
     *
     * @param entry the entry
     * @param text  the bytes of the file
     */
    public record Stored(Entry entry, byte[] text) {

        /**
         * Creates it; the bytes are copied.
         *
         * @param entry the entry
         * @param text  the bytes
         */
        public Stored {
            text = text.clone();
        }

        /**
         * The bytes of the file.
         *
         * @return a copy of them
         */
        @Override
        public byte[] text() {
            return text.clone();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Stored(var otherEntry, var otherText) && entry.equals(otherEntry)
                    && MessageDigest.isEqual(text, otherText);
        }

        @Override
        public int hashCode() {
            return entry.hashCode();
        }

        // never the text
        @Override
        public String toString() {
            return "Stored[" + entry + "]";
        }
    }

    /**
     * Creates the store over the configured folder.
     *
     * @param configuration the server's configuration
     */
    public StoredSpecifications(DynamicConfiguration configuration) {
        String configured = configuration.asMap().get(DIRECTORY);
        this.directory = configured == null || configured.isBlank() ? null
                : Path.of(configured).toAbsolutePath().normalize();
    }

    /**
     * Whether a folder is configured; without one there are no stored specifications.
     *
     * @return {@code true} when {@value #DIRECTORY} is set
     */
    public boolean isConfigured() {
        return directory != null;
    }

    /**
     * Whether a name is one a specification is stored under: an ASCII letter or digit, then letters, digits,
     * {@code .}, {@code _} and {@code -}, at most 100 characters, not ending in {@code .}, and no name of an endpoint.
     *
     * @param name the name
     * @return {@code true} if it is
     */
    public static boolean isName(String name) {
        return name != null && NAME.matcher(name).matches() && !name.endsWith(".") && !RESERVED.contains(name);
    }

    /**
     * The stored specifications, by name. A folder that is not there yet holds none.
     *
     * @return the entries
     * @throws UncheckedIOException if the folder or a file cannot be read
     */
    public List<Entry> list() {
        if (directory == null || Files.notExists(directory)) {
            return List.of();
        }
        List<Entry> entries = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory)) {
            for (Path file : files) {
                String fileName = String.valueOf(file.getFileName());
                if (!fileName.endsWith(SUFFIX)) {
                    continue;
                }
                String name = fileName.substring(0, fileName.length() - SUFFIX.length());
                if (isName(name)) {
                    read(name).ifPresent(stored -> entries.add(stored.entry()));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        entries.sort(Comparator.comparing(Entry::name));
        return entries;
    }

    /**
     * Reads a stored specification.
     *
     * @param name its name
     * @return it, or empty when there is none
     * @throws IllegalArgumentException if the name is none ({@link #isName})
     * @throws UncheckedIOException     if the file cannot be read
     */
    public Optional<Stored> read(String name) {
        Path file = file(name);
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            byte[] text = Files.readAllBytes(file);
            return Optional.of(new Stored(entry(name, text, Files.getLastModifiedTime(file).toInstant()), text));
        } catch (NoSuchFileException _) {
            return Optional.empty();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Stores a specification, replacing what the name holds: written to a temporary file of the folder and moved in
     * place, so a reader sees the old text or the new one. The folder is made when it is not there.
     *
     * @param name        its name
     * @param text        the bytes of the text
     * @param ifMatch     the value of the request's {@code If-Match}, or {@code null}: the entity tags the stored text
     *                    must have one of, or {@code *} for any stored text
     * @param ifNoneMatch the value of the request's {@code If-None-Match}, or {@code null}: the entity tags the stored
     *                    text must have none of, or {@code *} when the name must hold no text
     * @return the entry, or empty when a precondition is given and not met, and nothing is written
     * @throws IllegalArgumentException if the name is none
     * @throws UncheckedIOException     if the file cannot be written
     */
    public Optional<Entry> write(String name, byte[] text, String ifMatch, String ifNoneMatch) {
        Path file = file(name);
        writing.lock();
        try {
            if (ifMatch != null && !matches(ifMatch, read(name))) {
                return Optional.empty();
            }
            if (ifNoneMatch != null && matches(ifNoneMatch, read(name))) {
                return Optional.empty();
            }
            Files.createDirectories(directory);
            Path temporary = Files.createTempFile(directory, ".put-", ".tmp");
            try {
                Files.write(temporary, text);
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temporary);
            }
            return Optional.of(entry(name, text, Files.getLastModifiedTime(file).toInstant()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            writing.unlock();
        }
    }

    /**
     * Deletes a stored specification.
     *
     * @param name its name
     * @return {@code true} when there was one
     * @throws IllegalArgumentException if the name is none
     * @throws UncheckedIOException     if the file cannot be deleted
     */
    public boolean delete(String name) {
        Path file = file(name);
        writing.lock();
        try {
            return Files.isRegularFile(file) && Files.deleteIfExists(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            writing.unlock();
        }
    }

    // the file of a name: the name is checked first, and the path made of it is a file of the folder itself
    private Path file(String name) {
        if (directory == null || !isName(name)) {
            throw new IllegalArgumentException("Not a name of a stored specification");
        }
        Path file = directory.resolve(name + SUFFIX).normalize();
        if (!directory.equals(file.getParent())) {
            throw new IllegalArgumentException("Not a name of a stored specification");
        }
        return file;
    }

    // whether there is a stored text, and the tags name it or are *
    private static boolean matches(String tags, Optional<Stored> stored) {
        if (stored.isEmpty()) {
            return false;
        }
        String etag = stored.get().entry().etag();
        for (String tag : tags.split(",")) {
            String given = tag.strip();
            if ("*".equals(given) || etag.equals(given) || etag.equals("\"" + given + "\"")) {
                return true;
            }
        }
        return false;
    }

    private static Entry entry(String name, byte[] text, Instant modified) {
        try {
            String sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text));
            return new Entry(name, text.length, modified, "\"" + sha256 + "\"");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("The JDK has no SHA-256", e);
        }
    }
}
