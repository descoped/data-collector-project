package io.descoped.dc.server.integrity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import com.fasterxml.jackson.databind.SequenceWriter;

import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Writes JSON nodes to a file as one JSON array, flushing every few nodes.
 */
public class JsonArrayWriter implements AutoCloseable {

    private static final ObjectMapper JSON = new ObjectMapper();
    private final FileOutputStream out;
    private final SequenceWriter sequenceWriter;
    private final int flushBufferCount;
    private final AtomicInteger counter = new AtomicInteger(0);

    /**
     * Opens the file.
     *
     * @param workPath         the directory
     * @param filename         the file's name
     * @param flushBufferCount the number of nodes between flushes
     */
    public JsonArrayWriter(Path workPath, String filename, int flushBufferCount) {
        this.flushBufferCount = flushBufferCount;
        try {
            Files.createDirectories(workPath);
            out = new FileOutputStream(workPath.resolve(filename).toFile());
            ObjectWriter writer = JSON.writerWithDefaultPrettyPrinter();
            sequenceWriter = writer.writeValues(out);
            sequenceWriter.init(true);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * The object mapper of the nodes it writes.
     *
     * @return the mapper
     */
    public ObjectMapper mapper() {
        return JSON;
    }

    /**
     * Writes a node.
     *
     * @param node the node
     */
    public void write(JsonNode node) {
        try {
            sequenceWriter.write(node);
            if (counter.incrementAndGet() == flushBufferCount) {
                sequenceWriter.flush();
                counter.set(0);
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public void close() {
        try {
            sequenceWriter.flush();
            sequenceWriter.close();
            out.close();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
