package io.descoped.dc.apidoc.odata;

import io.descoped.dc.api.draft.ApiDocument;
import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.api.draft.ApiDocumentReader;
import io.descoped.dc.api.draft.ApiOutline;
import io.descoped.dc.api.draft.Resource;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The reader {@code odata}: an OData {@code $metadata} document, CSDL XML 4.0 or 4.01, read into the outline dc drafts
 * a specification from. It reads the entity types with their base types, keys, properties and navigation properties,
 * the entity sets and singletons, the functions bound to them, and the annotations of three of OASIS's vocabularies,
 * each known by its namespace: Core ({@code OptimisticConcurrency}), Capabilities ({@code ChangeTracking},
 * {@code ExpandRestrictions}) and Authorization ({@code SecuritySchemes}, {@code Authorizations}). A path a person
 * names is resolved segment by segment: an entity set or a singleton, a key ({@code {name}}, or a key as written), a
 * navigation property, and a function bound to what is before it that takes no other parameter.
 * <p>
 * A resource pages by the next link OData gives whenever a service pages ({@code @odata.nextLink} in 4.0,
 * {@code @nextLink} in 4.01, by the document's version). It tracks changes when its entity set says so
 * ({@code Capabilities.ChangeTracking}, asked with {@code Prefer: odata.track-changes}), or when its path ends in a
 * function named {@code delta} that returns a collection of what it is bound to, a service's convention that the
 * reader marks as found by its name. It fetches nothing: no {@code edmx:Reference}, no DTD; a DOCTYPE is refused.
 */
public final class ODataReader implements ApiDocumentReader {

    // the most of a document's head that reads() looks at
    private static final int HEAD = 4096;

    /** Creates the reader; it holds nothing. */
    public ODataReader() {
        // a reader keeps no state between calls
    }

    @Override
    public String name() {
        return "odata";
    }

    @Override
    public String title() {
        return "OData CSDL XML 4.0 and 4.01 ($metadata)";
    }

    @Override
    public boolean reads(byte[] head) {
        String text = new String(head, 0, Math.min(head.length, HEAD), StandardCharsets.UTF_8);
        return text.contains("Edmx") && text.contains(Csdl.EDMX);
    }

    @Override
    public List<String> resources(ApiDocument document) throws ApiDocumentException {
        Csdl csdl = Csdl.of(XmlTree.read(document.bytes()));
        Set<String> resources = new LinkedHashSet<>();
        for (Csdl.EntitySet set : csdl.sets.values()) {
            if (!shows(set.name())) {
                // a name with a line break or an escape would reach a terminal as it is, as a resource of its own
                continue;
            }
            resources.add("/" + set.name());
            if (Outlines.delta(csdl, set.type(), true) != null) {
                resources.add("/" + set.name() + "/delta");
            }
        }
        return new ArrayList<>(resources);
    }

    // the rule of the API's outline, and of the other readers: a control, a line or paragraph separator and a format
    // character (a direction mark) do not show
    private static boolean shows(String text) {
        return text.chars().noneMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.LINE_SEPARATOR
                || Character.getType(c) == Character.PARAGRAPH_SEPARATOR || Character.getType(c) == Character.FORMAT);
    }

    @Override
    public ApiOutline read(ApiDocument document, List<String> resources) throws ApiDocumentException {
        if (resources.isEmpty()) {
            throw new ApiDocumentException("no resource is named: name one of the document's");
        }
        Csdl csdl = Csdl.of(XmlTree.read(document.bytes()));
        try {
            Outlines outlines = new Outlines(csdl);
            List<Resource> read = new ArrayList<>(resources.size());
            for (String resource : resources) {
                read.add(outlines.resource(resource));
            }
            return new ApiOutline(csdl.title(), "OData " + csdl.version, document.serviceRoot(), List.of(), read,
                    outlines.logins(), List.of());
        } catch (IllegalArgumentException e) {
            // a record of the outline refused a name of the document: the message names the field, never the text
            throw new ApiDocumentException("a name in the document cannot be used in a draft: " + e.getMessage());
        }
    }
}
