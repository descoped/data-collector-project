package io.descoped.dc.connector.sharepoint.rest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.connector.Answer;
import io.descoped.dc.connector.sharepoint.graph.Codes;
import io.descoped.dc.connector.sharepoint.graph.Graph;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Who has access to a securable object of SharePoint (a web, a list or a list item), as its REST API gives it: the
 * object's role assignments, each with its {@code Member}, the user or group that has the role, and its
 * {@code RoleDefinitionBindings}, the permission levels the member has on the object (SharePoint's
 * {@code SP.RoleAssignment}, {@code SP.Principal} and {@code SP.RoleDefinition}). Whether the object has role
 * assignments of its own or inherits its parent's is its {@code HasUniqueRoleAssignments}, which the service does not
 * give unless it is selected.
 * <ul>
 * <li>{@link #unique} asks for {@code ?$select=HasUniqueRoleAssignments} of the object.</li>
 * <li>{@link #assignments} reads {@code /roleassignments?$expand=Member,RoleDefinitionBindings} to its last page and
 * gives one document, {@code {"value":[...]}}, each role assignment as the service gave it, in its order. Nothing is
 * left out: a member's login name and e-mail address are what the source says, and a role assignment holds no
 * credential.</li>
 * <li>{@link #hash} is the hash of the document with its role assignments sorted by their principal's id, so that a
 * change of the order the service answers in does not look like a change of who has access.</li>
 * </ul>
 * {@code 404} says the object is gone; any other answer than {@code 200} fails the run with
 * {@code sharepoint.refused}.
 */
public final class Roles {

    private static final String EXPAND = "/roleassignments?$expand=Member,RoleDefinitionBindings";
    private static final String VALUE = "value";

    private Roles() {
    }

    /**
     * Whether an object has role assignments of its own.
     */
    public enum Own {
        /**
         * It has role assignments of its own, or the service leaves the property out (the role assignments are then
         * read, which for an object that inherits are its parent's).
         */
        YES,
        /**
         * It inherits its parent's.
         */
        NO,
        /**
         * The object is gone.
         */
        GONE
    }

    /**
     * The role assignments of an object, as one document, and the answer it began in.
     *
     * @param document {@code {"value":[...]}}
     * @param from     the first answer
     */
    public record Read(ObjectNode document, Answer from) {
    }

    /**
     * Whether an object has role assignments of its own.
     *
     * @param rest the REST API
     * @param at   the object's URL: {@code {site}/_api/web}, {@code {site}/_api/web/lists(guid'{id}')}
     * @return whether it has, or that it is gone
     * @throws InterruptedException when the run was stopped
     */
    public static Own unique(Rest rest, String at) throws InterruptedException {
        Answer answer = rest.get(at + "?$select=HasUniqueRoleAssignments");
        if (answer.status() == 404) {
            return Own.GONE;
        }
        if (answer.status() != 200) {
            throw Rest.failed(Codes.REFUSED, "whether an object has role assignments of its own", answer);
        }
        JsonNode has = Rest.json(answer).get("HasUniqueRoleAssignments");
        return has == null || !has.isBoolean() || has.asBoolean() ? Own.YES : Own.NO;
    }

    /**
     * The role assignments of an object, read to the last page.
     *
     * @param rest the REST API
     * @param at   the object's URL, as for {@link #unique}, or {@code {list}/items({id})}
     * @param keepUrls whether the groups of sharing links are stored as they are ({@code links keep-urls}), and not
     *                 less their share ids ({@link SharingLinks})
     * @return what the service gave, or {@code null} when it answers {@code 404}
     * @throws InterruptedException when the run was stopped
     */
    public static Read assignments(Rest rest, String at, boolean keepUrls) throws InterruptedException {
        Answer first = rest.get(at + EXPAND);
        if (first.status() == 404) {
            return null;
        }
        ObjectNode document = Graph.object();
        ArrayNode all = document.putArray(VALUE);
        Answer page = first;
        while (true) {
            if (page.status() != 200) {
                throw Rest.failed(Codes.REFUSED, "the role assignments of an object", page);
            }
            JsonNode json = Rest.json(page);
            json.path(VALUE).forEach(each -> all.add(keepUrls ? each : SharingLinks.withhold(each)));
            String next = Rest.next(json);
            if (next == null) {
                return new Read(document, first);
            }
            page = rest.get(next);
        }
    }

    /**
     * The hash of a document of role assignments, whatever the order of its assignments.
     *
     * @param document {@code {"value":[...]}}
     * @return 16 hex digits
     */
    public static String hash(ObjectNode document) {
        List<JsonNode> sorted = new ArrayList<>();
        document.path(VALUE).forEach(sorted::add);
        sorted.sort(Comparator.comparingLong((JsonNode each) -> each.path("PrincipalId").asLong(Long.MIN_VALUE))
                .thenComparing(JsonNode::toString));
        ArrayNode canonical = Graph.object().putArray(VALUE);
        sorted.forEach(canonical::add);
        return Graph.hash(canonical);
    }
}
