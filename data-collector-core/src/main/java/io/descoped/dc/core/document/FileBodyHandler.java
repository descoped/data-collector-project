package io.descoped.dc.core.document;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A {@link DecodingBodyHandler} that appends the decoded response body to a file and, when the download completes,
 * decompresses the file in place if it is a gzip file (content, as of an {@code application/gzip} download, and not a
 * content coding), within the same most. A handler receives the body of one request.
 */
public class FileBodyHandler extends DecodingBodyHandler<Path> {

    private static final Logger LOG = LoggerFactory.getLogger(FileBodyHandler.class);

    private static final FileAttribute<Set<PosixFilePermission>> OWNER_ONLY = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"));
    private static final String NO_BOUND = "no bound";

    /**
     * The file the body is written to.
     */
    protected final Path file;
    private final AtomicBoolean claimed = new AtomicBoolean();
    // open from the first bytes to the end of the body, so a large stream does not open the file for each piece;
    // guarded by the handler's lock
    private FileChannel channel;

    /**
     * Creates a handler that writes to a file, without a most.
     *
     * @param file the file, which must exist and be writable
     * @throws NullPointerException  if the file is {@code null}
     * @throws IllegalStateException if the file is not writable
     */
    public FileBodyHandler(Path file) {
        this(file, Long.MAX_VALUE, NO_BOUND);
    }

    /**
     * Creates a handler that writes at most a number of bytes to a file.
     *
     * @param file     the file, which must exist and be writable
     * @param maxBytes the most decoded bytes it reads, and the most the file holds once decompressed
     * @param bound    what sets the most, as the refusal of a larger body names it
     * @throws NullPointerException  if the file is {@code null}
     * @throws IllegalStateException if the file is not writable
     */
    public FileBodyHandler(Path file, long maxBytes, String bound) {
        super(maxBytes, bound);
        Objects.requireNonNull(file);
        this.file = file;
        if (!Files.isWritable(file)) {
            throw new IllegalStateException("The file '" + file.toString() + "' is NOT readable!");
        }
    }

    @Override
    public void onSubscribe(Flow.Subscription subscription) {
        LOG.info("Start download: {}", file);
        super.onSubscribe(subscription);
    }

    @Override
    void write(ByteBuffer buffer) {
        try {
            if (channel == null) {
                channel = FileChannel.open(file, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
            }
            while (buffer.hasRemaining()) {
                channel.write(buffer);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    void release() {
        if (channel == null) {
            return;
        }
        try {
            channel.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            channel = null;
        }
    }

    @Override
    void finished() {
        release();
        LOG.info("Download completed: {}", file);
        tryDecompress();
    }

    private void tryDecompress() {
        if (!CompressUtils.isGzipCompressed(file)) {
            return;
        }

        Path tempFile = null;
        try {
            LOG.info("Decompress file: {}", file);
            tempFile = createOwnerOnlyTempFile();
            if (!Files.isWritable(tempFile)) {
                throw new IllegalStateException("Decompression temp file is not writable: " + tempFile.toString());
            }

            if (!CompressUtils.gunzip(file, tempFile, maxBytes())) {
                throw ResponseRefusedException.tooLarge(maxBytes(), bound());
            }

            LOG.info("Move file from: {} to {}", tempFile, file);
            Files.move(tempFile, file, StandardCopyOption.ATOMIC_MOVE);

        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            delete(tempFile);
        }
    }

    // the temporary file of a decompression that did not take the place of the file
    private static void delete(Path tempFile) {
        if (tempFile == null) {
            return;
        }
        try {
            Files.deleteIfExists(tempFile);
        } catch (IOException _) {
            LOG.warn("A temporary file could not be deleted: {}", tempFile.getFileName());
        }
    }

    /**
     * Claims this handler for a request; a handler receives the body of one request only.
     *
     * @return true for the first claim, false when a request already has it
     */
    public boolean claim() {
        return claimed.compareAndSet(false, true);
    }

    /**
     * The handler for the next attempt of a request: this one stops (its subscription is cancelled and it writes no
     * more), the file is emptied, and the new handler writes it from the start.
     *
     * @return the new handler, of the same file
     */
    public FileBodyHandler restart() {
        stop();
        synchronized (lock) {
            try {
                Files.write(file, new byte[0], StandardOpenOption.TRUNCATE_EXISTING);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return newHandler(file);
    }

    FileBodyHandler newHandler(Path file) {
        return new FileBodyHandler(file, maxBytes(), bound());
    }

    static FileBodyHandler ofFile(Path file) {
        return new FileBodyHandler(file);
    }

    /**
     * The file the body is written to.
     *
     * @return the file
     */
    public Path getFile() {
        return file;
    }

    @Override
    public Path body() {
        return getFile();
    }

    /**
     * Creates a temporary file only its owner can access: {@code rw-------} on a file system with POSIX permissions, and
     * on one without them (Windows) an ACL with a single entry, for the user running dc.
     *
     * @return the file
     * @throws IOException if it cannot be created
     */
    public static Path createOwnerOnlyTempFile() throws IOException {
        String prefix = UUID.randomUUID().toString();
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            return Files.createTempFile(prefix, null, OWNER_ONLY);
        }
        UserPrincipal owner = FileSystems.getDefault().getUserPrincipalLookupService().lookupPrincipalByName(System.getProperty("user.name"));
        return Files.createTempFile(prefix, null, ownerOnlyAcl(owner));
    }

    static FileAttribute<List<AclEntry>> ownerOnlyAcl(UserPrincipal owner) {
        List<AclEntry> acl = List.of(AclEntry.newBuilder()
                .setType(AclEntryType.ALLOW)
                .setPrincipal(owner)
                .setPermissions(EnumSet.allOf(AclEntryPermission.class))
                .build());
        return new FileAttribute<>() {
            @Override
            public String name() {
                return "acl:acl";
            }

            @Override
            public List<AclEntry> value() {
                return acl;
            }
        };
    }
}
