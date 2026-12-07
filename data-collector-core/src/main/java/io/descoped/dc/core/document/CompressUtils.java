package io.descoped.dc.core.document;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPInputStream;

/**
 * Gzip files: whether a file is compressed, and its decompression.
 */
public class CompressUtils {

    private CompressUtils() {
    }

    private static final int BUFFER_SIZE = 64 * 1024;

    /**
     * Whether a file starts with the gzip magic number.
     *
     * @param file the file
     * @return {@code true} if it is gzip compressed
     * @throws RuntimeException if the file cannot be read
     */
    public static boolean isGzipCompressed(Path file) {
        try {
            try (FileInputStream fis = new FileInputStream(file.toFile())) {
                byte[] buf = new byte[4];
                if (fis.read(buf) != -1) {
                    return isGzipCompressed(buf);
                }
                return false;
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Whether bytes start with the gzip magic number.
     *
     * @param compressed the bytes, at least two
     * @return {@code true} if they are gzip compressed
     */
    public static boolean isGzipCompressed(final byte[] compressed) {
        return (compressed[0] == (byte) (GZIPInputStream.GZIP_MAGIC)) && (compressed[1] == (byte) (GZIPInputStream.GZIP_MAGIC >> 8));
    }

    /**
     * Decompresses a gzip file into another file, at most a number of bytes.
     *
     * @param file     the compressed file
     * @param target   the file to write
     * @param maxBytes the most bytes to write
     * @return {@code false} when the content is larger than the most; the target then holds only a part of it
     * @throws IOException if the file is not gzip, or reading or writing fails
     */
    public static boolean gunzip(Path file, Path target, long maxBytes) throws IOException {
        try (InputStream in = new GZIPInputStream(Files.newInputStream(file), BUFFER_SIZE);
             OutputStream out = Files.newOutputStream(target)) {
            byte[] buffer = new byte[BUFFER_SIZE];
            long written = 0;
            int length;
            while ((length = in.read(buffer)) != -1) {
                written += length;
                if (written > maxBytes) {
                    return false;
                }
                out.write(buffer, 0, length);
            }
            return true;
        }
    }
}
