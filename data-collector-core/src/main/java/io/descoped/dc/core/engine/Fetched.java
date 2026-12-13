package io.descoped.dc.core.engine;

import io.descoped.dc.api.fetch.FetchInfo;
import io.descoped.dc.core.document.FileBodyHandler;
import io.descoped.dc.core.http.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;

/**
 * A response a function fetched, with what the content store writes in a manifest about its request, and the
 * temporary file its body went to, for an item stream.
 *
 * @param response the response
 * @param info     the request's URL, status, masked headers and duration, as the stream keeps them: what a secret wrote
 *                 in a URL is masked, and the URL of the answer at another origin than the request's is its origin
 *                 alone, but for a crawl's request
 * @param finalUrl the URL the answer came from, at the end of its redirects, as it was asked: what reads the answer's
 *                 URL (a login's cookies, a crawl's canonical URL) reads this one, never the record's
 * @param shown    the request's URL and the answer's as a log, a failure and {@code /health} are given them: what a
 *                 secret, a setting or a call wrote in them masked, as a dry run shows it, and the answer's at another
 *                 origin than the request's by its origin alone, but for a crawl's request
 * @param file     the handler of the file the body went to, or {@code null} when the body is in memory
 * @param document the body as queries read it, with its kind; empty when the body went to a file
 */
public record Fetched(Response response, FetchInfo info, String finalUrl, Shown shown, FileBodyHandler file, Doc document) {

    /**
     * The URLs of a fetch as they are shown.
     *
     * @param url      the request's URL
     * @param finalUrl the answer's URL, at the end of its redirects
     */
    public record Shown(String url, String finalUrl) {
    }

    private static final Logger LOG = LoggerFactory.getLogger(Fetched.class);

    /**
     * The body, read into memory; empty when the body went to a file.
     *
     * @return the body
     */
    public byte[] body() {
        return response.body();
    }

    /**
     * Deletes the file the body went to, if it did.
     */
    public void deleteFile() {
        delete(file);
    }

    /**
     * Stops a handler of a temporary file, so it writes no more, and deletes its file. A file that cannot be deleted
     * is logged, by its name only, and does not fail the run.
     *
     * @param file the handler, or {@code null}
     */
    static void delete(FileBodyHandler file) {
        if (file == null) {
            return;
        }
        file.stop();
        try {
            Files.deleteIfExists(file.getFile());
        } catch (IOException _) {
            LOG.warn("A temporary file could not be deleted: {}", file.getFile().getFileName());
        }
    }
}
