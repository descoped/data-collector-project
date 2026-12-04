package io.descoped.dc.core.document;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * A {@link FileBodyHandler} of a new temporary file that only its owner can read and write.
 */
public class TempFileBodyHandler extends FileBodyHandler {

    private static final Logger LOG = LoggerFactory.getLogger(TempFileBodyHandler.class);

    /**
     * Creates the handler of a new temporary file.
     */
    public TempFileBodyHandler() {
        super(createTempFile());
    }

    TempFileBodyHandler(Path file) {
        super(file);
    }

    @Override
    FileBodyHandler newHandler(Path file) {
        return new TempFileBodyHandler(file);
    }

    static Path createTempFile() {
        try {
            return createOwnerOnlyTempFile();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Deletes the file.
     *
     * @throws IllegalStateException if the file was gone already
     */
    public void dispose() {
        try {
            if (!Files.deleteIfExists(this.file)) {
                throw new IllegalStateException("Unable to remove file: " + this.file);
            }
            LOG.trace("Remove temp file: {}", this.file);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Creates the handler of a new temporary file.
     *
     * @return the handler
     */
    public static TempFileBodyHandler ofFile() {
        return new TempFileBodyHandler();
    }
}
