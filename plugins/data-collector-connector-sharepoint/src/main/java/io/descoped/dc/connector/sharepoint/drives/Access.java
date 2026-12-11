package io.descoped.dc.connector.sharepoint.drives;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.connector.Answer;
import io.descoped.dc.api.connector.StreamSlot;
import io.descoped.dc.api.connector.WalkContext;
import io.descoped.dc.api.connector.WalkTasks;
import io.descoped.dc.connector.sharepoint.graph.Codes;
import io.descoped.dc.connector.sharepoint.graph.Graph;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;

/**
 * Who has access to a drive's items, as Graph lists it ({@code GET /drives/{d}/items/{i}/permissions}): the effective
 * permissions of an item, those set on it and those it inherits.
 * <ul>
 * <li>A permission is stored as Graph gives it ({@code roles}, {@code grantedToV2}, {@code grantedToIdentitiesV2},
 * {@code invitation}, {@code link}, {@code expirationDateTime}, {@code hasPassword}, {@code inheritedFrom}), less the
 * URL of a link that is a bearer credential. Microsoft's documentation says a sharing link "contains a unique token that
 * provides access to the item for anyone with the link" and that the {@code scope} {@code anonymous} means "anyone with
 * the link has access, without needing to sign in"; {@code shareId} is "a unique token that can be used to access this
 * shared item via the shares API", and the properties that contain secrets, {@code shareId} and {@code webUrl}, are
 * returned only to a caller that may create the permission. So the {@code link.webUrl}, the {@code link.webHtml} (an
 * {@code <iframe>} with the link) and the {@code shareId} of a permission whose link is not known to need a sign-in
 * ({@code scope} {@code organization}, {@code users} or {@code existingAccess}; a link with no scope is taken as
 * anonymous) are left out, and the permission says so in {@value #WITHHELD}; its id, type, scope, expiry, whether it
 * has a password and its identities stay. The URL of a link that needs a sign-in is kept, and with {@code links
 * keep-urls} so is every URL: credentials, which the topic's encryption protects.</li>
 * <li>A list Graph pages is read to its end and stored as one document, {@code {"value":[...]}}, in Graph's order.</li>
 * </ul>
 */
public final class Access {

    /**
     * The preferences of a drive's delta that show which items had their sharing changed: Microsoft's documentation of
     * {@code driveItem: delta} names {@code hierarchicalsharing} (sharing is given for the root of a permissions
     * hierarchy and for the items whose sharing changed) and {@code deltashowsharingchanges} (an item that appears
     * because its sharing changed has {@value #SHARED_CHANGED}), and says the second needs
     * {@code deltashowremovedasdeleted} and {@code deltatraversepermissiongaps}.
     */
    static final String PREFER = "hierarchicalsharing, deltashowremovedasdeleted, deltatraversepermissiongaps,"
            + " deltashowsharingchanges";

    /**
     * The annotation of an item of a delta that appears because its sharing changed.
     */
    static final String SHARED_CHANGED = "@microsoft.graph.sharedChanged";

    /**
     * The field of a permission that names what dc left out of it.
     */
    static final String WITHHELD = "@sharepoint.withheld";

    private static final Set<String> SIGN_IN = Set.of("organization", "users", "existingAccess");

    /**
     * The key of the document under a position.
     */
    static final String KEY = "permissions";

    /**
     * The record under the position of an item that was deleted, or that Graph does not give when asked.
     */
    static final String GONE = "permissions-gone";

    /**
     * The level of permissions the text asks for.
     */
    public enum Level {
        /**
         * No permission is read.
         */
        NONE,
        /**
         * The permissions of each library: its root's.
         */
        LIBRARIES,
        /**
         * The permissions of each library and of each folder and file in it.
         */
        FILES;

        /**
         * The name the state keeps for the level, {@code null} for none.
         *
         * @return the name
         */
        String mode() {
            return this == NONE ? null : name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * What the text asks for: the level of permissions, and whether the URLs of anonymous links are kept.
     *
     * @param level the level
     * @param urls  whether the URL of a link that needs no sign-in is stored
     */
    public record Wanted(Level level, boolean urls) {

        /**
         * No permission.
         */
        public static final Wanted NONE = new Wanted(Level.NONE, false);
    }

    /**
     * What a read gave: the document and the answer it began in, or nothing when Graph does not give the item.
     *
     * @param document the permissions
     * @param from     the first answer
     */
    record Read(ObjectNode document, Answer from) {
    }

    private Access() {
    }

    /**
     * Whether an item of a delta appears because its sharing changed.
     *
     * @param item the item
     * @return whether Graph marks it
     */
    static boolean changed(JsonNode item) {
        JsonNode mark = item.get(SHARED_CHANGED);
        return mark != null && (mark.isBoolean() ? mark.asBoolean() : "true".equalsIgnoreCase(mark.asText()));
    }

    /**
     * Asks for the place of an item's permissions, right after the item's own, and reads them at once with the other
     * documents of the page. An item given again in a pass has its place once.
     *
     * @param context  the walk's context
     * @param tasks    the group the reading is forked into
     * @param graph    Graph
     * @param at       the item's path: {@code /drives/{d}/items/{i}}
     * @param position the item's position
     * @param urls     whether the URL of an anonymous link is stored
     * @throws InterruptedException when the run was stopped
     */
    static void store(WalkContext context, WalkTasks tasks, Graph graph, String at, String position, boolean urls)
            throws InterruptedException {
        StreamSlot slot = context.expect(position + "/" + KEY);
        if (slot.repeated()) {
            slot.done();
            return;
        }
        tasks.fork(() -> {
            Read read = read(graph, at, urls);
            if (read == null) {
                slot.record(GONE, "{}".getBytes(StandardCharsets.UTF_8));
            } else {
                slot.entry(KEY, Graph.bytes(read.document()), read.from());
            }
            slot.done();
        });
    }

    /**
     * Writes the record that an item's permissions are gone with the item, at the place after the item's.
     *
     * @param context  the walk's context
     * @param position the position of the deleted item
     */
    static void gone(WalkContext context, String position) {
        StreamSlot slot = context.expect(position + "/" + KEY);
        slot.record(GONE, "{}".getBytes(StandardCharsets.UTF_8));
        slot.done();
    }

    /**
     * Reads the permissions of an item.
     *
     * @param graph Graph
     * @param at    the item's path: {@code /drives/{d}/items/{i}}
     * @param urls  whether the URL of an anonymous link is stored
     * @return what Graph gave, or {@code null} when it answers {@code 404}
     * @throws InterruptedException when the run was stopped
     */
    static Read read(Graph graph, String at, boolean urls) throws InterruptedException {
        Answer first = graph.get(at + "/permissions");
        if (first.status() == 404) {
            return null;
        }
        ObjectNode document = Graph.object();
        ArrayNode all = document.putArray("value");
        Answer page = first;
        while (true) {
            if (page.status() != 200) {
                throw Graph.failed(Codes.REFUSED, "the permissions of an item", page);
            }
            JsonNode json = Graph.json(page);
            for (JsonNode permission : json.path("value")) {
                all.add(urls ? permission : withoutCredentials(permission));
            }
            String next = Graph.text(json, Graph.NEXT_LINK);
            if (next == null) {
                return new Read(document, first);
            }
            page = graph.get(next);
        }
    }

    // whether the link's scope needs a sign-in; a link with no scope (Microsoft's own example of a view link has none)
    // is taken as anonymous
    private static boolean needsSignIn(ObjectNode link) {
        String scope = Graph.text(link, "scope");
        return scope != null && SIGN_IN.contains(scope);
    }

    // a permission less the properties that are a bearer credential: the URL and embed HTML of a link that needs no
    // sign-in, and the share's token of that permission
    private static JsonNode withoutCredentials(JsonNode permission) {
        if (permission instanceof ObjectNode object && object.get("link") instanceof ObjectNode link
                && !needsSignIn(link)) {
            ArrayNode withheld = Graph.object().putArray("withheld");
            for (String field : new String[] {"webUrl", "webHtml"}) {
                if (link.remove(field) != null) {
                    withheld.add("link." + field);
                }
            }
            if (object.remove("shareId") != null) {
                withheld.add("shareId");
            }
            if (!withheld.isEmpty()) {
                object.set(WITHHELD, withheld);
            }
        }
        return permission;
    }
}
