package io.descoped.dc.connector.sharepoint.rest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.connector.sharepoint.graph.Graph;

import java.util.Set;

/**
 * The groups SharePoint makes for its sharing links, which a role assignment may name as its member. A link has a hidden
 * group, named {@code SharingLinks.{item's unique id}.{kind}.{share id}} (its {@code LoginName} and {@code Title}): what
 * Microsoft's own sample of the groups of a site shows (the Graph Data Connect dataset of SharePoint groups, with the kind
 * {@code Flexible} and the description "This is a sharing link group.") and its {@code SharingLinkKind} lists as
 * {@code OrganizationView}, {@code OrganizationEdit}, {@code AnonymousView}, {@code AnonymousEdit} and {@code Flexible}.
 * Microsoft does not document the name, nor what a share id is worth to someone who holds it, so the connector takes the
 * safe side, as it does for the URL of a link of Graph: unless the text keeps the URLs of links ({@code links keep-urls}),
 * the share id of every such group is left out but the groups of the links that need a sign-in (the kinds
 * {@code Organization...}). A kind that is {@code Anonymous...}, {@code Flexible} (whose name does not say whether the
 * link is open to anyone), {@code Direct} or none Microsoft lists is left out. The assignment then carries
 * {@code "@sharepoint.withheld": ["Member.LoginName", "Member.Title"]} and the share id is the word {@code withheld}; its
 * {@code PrincipalId} stays, which tells the groups of two links of an item apart.
 */
final class SharingLinks {

    /**
     * The key that says what was left out of a role assignment, as with the permissions of Graph.
     */
    static final String WITHHELD = "@sharepoint.withheld";

    private static final String PREFIX = "SharingLinks.";
    // the kinds of a link that needs a sign-in
    private static final Set<String> SIGN_IN = Set.of("OrganizationView", "OrganizationEdit");
    private static final String LEFT_OUT = "withheld";

    private SharingLinks() {
    }

    /**
     * Leaves the share id of a sharing link's group out of a role assignment, when its link may be opened without
     * signing in or Microsoft does not say that it may not.
     *
     * @param assignment a role assignment, as the service gave it
     * @return the same assignment
     */
    static JsonNode withhold(JsonNode assignment) {
        if (!(assignment instanceof ObjectNode object) || !(object.get("Member") instanceof ObjectNode member)) {
            return assignment;
        }
        ArrayNode withheld = Graph.object().putArray("withheld");
        for (String field : new String[] {"LoginName", "Title"}) {
            String name = Graph.text(member, field);
            String left = name == null ? null : leftOut(name);
            if (left != null && !left.equals(name)) {
                member.put(field, left);
                withheld.add("Member." + field);
            }
        }
        if (!withheld.isEmpty()) {
            object.set(WITHHELD, withheld);
        }
        return assignment;
    }

    // the name of a sharing link's group without its share id, or the name when it is not one or needs a sign-in
    private static String leftOut(String name) {
        if (!name.startsWith(PREFIX)) {
            return name;
        }
        String[] parts = name.split("\\.", -1);
        if (parts.length >= 3 && SIGN_IN.contains(parts[2])) {
            return name;
        }
        if (parts.length < 4) {
            // not the form of Microsoft's sample: all after the prefix is left out
            return PREFIX + LEFT_OUT;
        }
        return parts[0] + "." + parts[1] + "." + parts[2] + "." + LEFT_OUT;
    }
}
