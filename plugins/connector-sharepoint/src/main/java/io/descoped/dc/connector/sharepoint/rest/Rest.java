package io.descoped.dc.connector.sharepoint.rest;

import com.fasterxml.jackson.databind.JsonNode;
import io.descoped.dc.api.connector.Answer;
import io.descoped.dc.api.connector.Ask;
import io.descoped.dc.api.connector.WalkFailedException;
import io.descoped.dc.connector.sharepoint.graph.Codes;
import io.descoped.dc.connector.sharepoint.graph.Graph;

import java.util.ArrayList;
import java.util.List;

/**
 * SharePoint's own REST API as the walk reads it, on the tenant's host ({@code https://{tenant}.sharepoint.com/{site}/
 * _api/...}), through dc with another login of the block than Graph's: a request is an {@link Ask} with an absolute URL
 * and the login's name ({@link Ask#withLogin}), so dc sends it with that login's session only to the origins the login
 * lists with {@code for}, and never sends the block's Graph token there. The answer is asked for as JSON without
 * metadata ({@code Accept: application/json;odata=nometadata}), and its error is read by its code alone, never its
 * message.
 *
 * @param graph the walk's Graph, which sends each request
 * @param login the name of the login the text names for these requests
 */
public record Rest(Graph graph, String login) {

    /**
     * The {@code Accept} header of a request: JSON without OData metadata, which Microsoft's reference of the REST
     * service shows for the stream of a list.
     */
    public static final String ACCEPT = "application/json;odata=nometadata";

    private static final List<String> NEXT_LINKS = List.of("odata.nextLink", "@odata.nextLink");

    /**
     * Sends a {@code GET}.
     *
     * @param url an absolute URL on the tenant's host
     * @return the answer
     * @throws InterruptedException when the run was stopped
     */
    public Answer get(String url) throws InterruptedException {
        return graph.send(Ask.get(url).header("Accept", ACCEPT).withLogin(login));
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
            return Graph.json(answer);
        } catch (WalkFailedException _) {
            throw new WalkFailedException(Codes.NOT_JSON + ": SharePoint's REST API returned a response that is not "
                    + "JSON");
        }
    }

    /**
     * The link of the next page of a collection, which the REST service gives as {@code odata.nextLink} (or, as the
     * OData that Graph speaks does, {@code @odata.nextLink}).
     *
     * @param page a page's JSON
     * @return the link, or {@code null} at the last page
     */
    public static String next(JsonNode page) {
        for (String name : NEXT_LINKS) {
            String link = Graph.text(page, name);
            if (link != null) {
                return link;
            }
        }
        return null;
    }

    /**
     * The code of the REST service's error in an answer: the exception's class name, which the service gives after a
     * number in {@code odata.error.code} ({@code -2147024891, System.UnauthorizedAccessException}); the {@code message}
     * is never read.
     *
     * @param answer the answer
     * @return the codes; empty when the body is no error of the REST service's
     */
    public static List<String> errorCodes(Answer answer) {
        List<String> codes = new ArrayList<>();
        JsonNode error;
        try {
            error = Graph.json(answer).path("odata.error");
        } catch (WalkFailedException _) {
            return codes;
        }
        String code = Graph.text(error, "code");
        if (code != null) {
            String name = code.substring(code.lastIndexOf(',') + 1).trim();
            if (name.matches("[A-Za-z0-9_.-]{1,100}")) {
                codes.add(name);
            }
        }
        return codes;
    }

    /**
     * A failure of the walk on an answer it cannot go on from, which names the code, what was asked, the status and the
     * REST service's error code, and nothing of the URL or the body.
     *
     * @param code   the code
     * @param what   what was asked
     * @param answer the answer
     * @return the failure
     */
    public static WalkFailedException failed(String code, String what, Answer answer) {
        List<String> codes = errorCodes(answer);
        return new WalkFailedException(code + ": SharePoint's REST API responded to " + what + " with "
                + answer.status()
                + (codes.isEmpty() ? "" : " ") + String.join("/", codes));
    }
}
