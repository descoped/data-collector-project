package io.descoped.dc.connector.sharepoint.graph;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.connector.Answer;
import io.descoped.dc.api.connector.Ask;
import io.descoped.dc.api.connector.WalkContext;
import io.descoped.dc.api.connector.WalkFailedException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * Microsoft Graph as the walk reads it, through dc ({@link WalkContext#send}): a request by a path after the source's
 * URL ({@code https://graph.microsoft.com/v1.0}) or by a link Graph gave, its answer read as JSON, a listing read to
 * its end by its {@code @odata.nextLink}s, and the code of an error. Graph's error {@code message} is never read: it
 * may name what the walk must not log.
 *
 * @param context the walk's context, which sends each request
 */
public record Graph(WalkContext context) {

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * The link of the next page of a listing or a delta.
     */
    public static final String NEXT_LINK = "@odata.nextLink";

    /**
     * The link a delta's last page gives, for the changes after it.
     */
    public static final String DELTA_LINK = "@odata.deltaLink";

    /**
     * An annotation of a driveItem that holds a pre-authenticated URL of its content, a credential for about an hour:
     * never stored.
     */
    public static final String DOWNLOAD_URL = "@microsoft.graph.downloadUrl";

    /**
     * Sends a {@code GET}.
     *
     * @param url a path after the source's URL, or a link Graph gave
     * @return the answer
     * @throws InterruptedException when the run was stopped
     */
    public Answer get(String url) throws InterruptedException {
        return context.send(Ask.get(url));
    }

    /**
     * Sends a request of its own, with the headers it carries.
     *
     * @param ask the request
     * @return the answer
     * @throws InterruptedException when the run was stopped
     */
    public Answer send(Ask ask) throws InterruptedException {
        return context.send(ask);
    }

    /**
     * A resource read to the end of its listing: each element of each page's {@code value}, with the answer of its
     * page.
     *
     * @param resource the resource
     * @param from     the answer it came in
     */
    public record Listed(JsonNode resource, Answer from) {
    }

    /**
     * A listing read to its end, page by page, by its {@code @odata.nextLink}s.
     *
     * @param url  the first page
     * @param what what is listed, for a failure: {@code the drives of a site}
     * @return the elements, in Graph's order
     * @throws InterruptedException when the run was stopped
     */
    public List<Listed> list(String url, String what) throws InterruptedException {
        List<Listed> listed = new ArrayList<>();
        pages(url, what, listed::addAll);
        return listed;
    }

    /**
     * What a walk does with each page of a listing.
     */
    @FunctionalInterface
    public interface Page {
        /**
         * Takes the elements of a page.
         *
         * @param listed the elements, in Graph's order
         * @throws InterruptedException when the run was stopped
         */
        void page(List<Listed> listed) throws InterruptedException;
    }

    /**
     * A listing read to its end, page by page, by its {@code @odata.nextLink}s, each page given as it comes: so a
     * listing of any length is never held whole.
     *
     * @param url  the first page
     * @param what what is listed, for a failure: {@code the pages of a site}
     * @param each what is done with each page
     * @throws InterruptedException when the run was stopped
     */
    public void pages(String url, String what, Page each) throws InterruptedException {
        String next = url;
        while (next != null) {
            Answer page = get(next);
            if (page.status() != 200) {
                throw failed(Codes.REFUSED, what, page);
            }
            JsonNode json = json(page);
            List<Listed> listed = new ArrayList<>();
            for (JsonNode resource : json.path("value")) {
                listed.add(new Listed(resource, page));
            }
            each.page(listed);
            next = text(json, NEXT_LINK);
        }
    }

    /**
     * An answer's body as JSON.
     *
     * @param answer the answer
     * @return the JSON
     * @throws WalkFailedException if it is not JSON
     */
    public static JsonNode json(Answer answer) {
        try {
            return JSON.readTree(answer.body());
        } catch (IOException _) {
            throw new WalkFailedException(Codes.NOT_JSON + ": Graph answered with what is not JSON");
        }
    }

    /**
     * A JSON text, such as a part's state.
     *
     * @param text the text
     * @return the JSON
     * @throws WalkFailedException if it is not JSON
     */
    public static JsonNode json(String text) {
        try {
            return JSON.readTree(text);
        } catch (IOException _) {
            throw new WalkFailedException(Codes.NOT_JSON + ": a part of the walk's state is not JSON");
        }
    }

    /**
     * A new JSON object.
     *
     * @return the object
     */
    public static ObjectNode object() {
        return JSON.createObjectNode();
    }

    /**
     * The bytes of JSON, as stored.
     *
     * @param json the JSON
     * @return its UTF-8 bytes
     */
    public static byte[] bytes(JsonNode json) {
        return json.toString().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * A field that is text, or {@code null}.
     *
     * @param json  the object
     * @param field the field
     * @return its text, or {@code null} when it is missing or not text
     */
    public static String text(JsonNode json, String field) {
        JsonNode value = json.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }

    /**
     * The code of Graph's error in an answer: {@code error.code}, and the code of its inner error when it has one, as
     * Graph nests the more precise code. The {@code message} is never read.
     *
     * @param answer the answer
     * @return the codes, outer first; empty when the body is no error of Graph's
     */
    public static List<String> errorCodes(Answer answer) {
        List<String> codes = new ArrayList<>();
        JsonNode error;
        try {
            error = JSON.readTree(answer.body()).path("error");
        } catch (IOException _) {
            return codes;
        }
        while (error != null && error.isObject()) {
            String code = text(error, "code");
            if (code != null && code.matches("[A-Za-z0-9_.-]{1,100}")) {
                codes.add(code);
            }
            error = error.get("innerError") != null ? error.get("innerError") : error.get("innererror");
        }
        return codes;
    }

    /**
     * A failure of the walk on an answer it cannot go on from, which names the code of the failure, what was asked,
     * the status and Graph's error codes, and nothing of the URL or the body.
     *
     * @param code   the code
     * @param what   what was asked
     * @param answer the answer
     * @return the failure
     */
    public static WalkFailedException failed(String code, String what, Answer answer) {
        List<String> codes = errorCodes(answer);
        return new WalkFailedException(code + ": Graph answered " + what + " with " + answer.status()
                + (codes.isEmpty() ? "" : " ") + String.join("/", codes));
    }

    /**
     * What tells a version of a resource: its {@code eTag} without its quotes, or, when Graph gave none, the hash of
     * its JSON.
     *
     * @param resource the resource as Graph gave it
     * @return the tag
     */
    public static String tag(JsonNode resource) {
        String eTag = text(resource, "eTag");
        return eTag != null ? eTag.replace("\"", "") : hash(resource);
    }

    /**
     * 16 hex digits of SHA-256 of a resource's JSON as Graph gave it.
     *
     * @param json the JSON
     * @return the hash
     */
    public static String hash(JsonNode json) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes(json));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("The JDK has no SHA-256", e);
        }
    }
}
