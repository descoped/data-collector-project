package io.descoped.dc.connector.sharepoint.drives;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.connector.Answer;
import io.descoped.dc.api.connector.Ask;
import io.descoped.dc.api.connector.Download;
import io.descoped.dc.api.connector.StreamSlot;
import io.descoped.dc.api.connector.WalkContext;
import io.descoped.dc.api.connector.WalkFailedException;
import io.descoped.dc.api.connector.WalkTasks;
import io.descoped.dc.connector.sharepoint.graph.Codes;
import io.descoped.dc.connector.sharepoint.graph.DeltaPart;
import io.descoped.dc.connector.sharepoint.graph.Graph;
import io.descoped.dc.connector.sharepoint.graph.Parts;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * A drive's part of a pass: its delta ({@link DeltaPart}), page by page, each page a batch.
 * <ul>
 * <li>Each item of a page is an entry at {@code item:{driveId}/{itemId}:{eTag}}, with the item as Graph gave it under
 * {@code item}, less {@code @microsoft.graph.downloadUrl}, a credential; a deleted item is at
 * {@code item:{driveId}/{itemId}:deleted:{pass}}. An item Graph gives twice in a pass with the same eTag is written
 * once, by dc's rule, and its content is not downloaded again ({@link StreamSlot#repeated()}).</li>
 * <li>A file's content is downloaded through {@code /content}, whose redirect to the file's host dc follows, without
 * the login: under {@code content}, as it came.</li>
 * <li>With {@code versions all}, a file's versions as Graph lists them (newest first, the current one first) under
 * {@code versions}, less each version's {@code @microsoft.graph.downloadUrl}, a credential, and with
 * {@code files none} that list only; and the bytes of each previous version under {@code version/{id}}, downloaded
 * through {@code /versions/{id}/content} the same way: every previous version in a pass that lists the drive from its
 * start, and those modified since the pass before began in a pass that reads the drive's changes. Graph does not give the
 * current version through {@code /versions}: it is the content.</li>
 * <li>Every document, the content or a previous version, is held to one rule: one above the text's most gets a record
 * ({@code content-skipped}, {@code version-skipped/{id}}); one larger than one message of the store is stored in
 * parts, the first under the item, each next one at a place of its own ({@code {position}/part/{n}},
 * {@code {position}/version/{id}/part/{n}}); one gone before its download gets a record ({@code content-gone},
 * {@code version-gone/{id}}).</li>
 * <li>With {@code permissions}, who has access ({@link Access}): at {@code files} each folder's and file's, at
 * {@code libraries} the drive's root's, as a document at the position after the item's, {@code {position}/permissions},
 * and a record {@code permissions-gone} there for an item deleted, or one Graph does not give when asked. The delta is
 * asked with Graph's preferences for the changes of sharing: a pass that lists the drive from its start reads the
 * permissions of every item it gives, and a pass that reads changes those of every item the delta gives
 * (Graph documents that an item appears with {@code @microsoft.graph.sharedChanged} when its sharing changed, and
 * leaves open whether an item new or moved below a folder is marked, so none is left out); the root only when Graph
 * marks it. A folder Graph marks owes the drive a {@link Sweep}, since it does not say whether the items below it
 * are marked.</li>
 * <li>The documents of a file are downloaded at once with the other files' of the page, unless one of them is stored
 * in parts: then here, on the walk's thread, so that its parts follow the item. With {@code versions all} the list of
 * a file's versions is read here too, since the sizes in it decide.</li>
 * </ul>
 */
public final class DriveWalk {

    private static final String VALUE = "value";
    private static final String DRIVES = "/drives/";

    private final Graph graph;
    private final WalkContext context;
    private final String driveId;
    private final long pass;
    private final long most;
    private final boolean versions;
    private final Access.Level level;
    private final boolean urls;
    private final DeltaPart delta;

    private DriveWalk(Graph graph, String driveId, long pass, long most, boolean versions, Access.Wanted access) {
        this.graph = graph;
        this.context = graph.context();
        this.driveId = driveId;
        this.pass = pass;
        this.most = most;
        this.versions = versions;
        this.level = access.level();
        this.urls = access.urls();
        this.delta = new DeltaPart(graph, Parts.drive(driveId), DRIVES + driveId + "/root/delta", pass, true,
                "a drive's delta").mode(level.mode());
        if (level != Access.Level.NONE) {
            delta.header("Prefer", Access.PREFER);
        }
        if (level == Access.Level.FILES) {
            // the changed items alone, not the folders above them: each would have its permissions read for nothing
            delta.headerForChanges("deltaExcludeParent", "true");
        }
    }

    /**
     * Walks a drive's part of a pass.
     *
     * @param graph    Graph
     * @param driveId  the drive
     * @param pass     the pass
     * @param most     the most bytes of a file whose content is stored, {@link Long#MAX_VALUE} for every file, 0 for
     *                 none
     * @param versions whether each file's previous versions are stored
     * @param access   whose permissions are stored, and whether the URLs of anonymous links are
     * @throws InterruptedException when the run was stopped
     */
    public static void walk(Graph graph, String driveId, long pass, long most, boolean versions,
            Access.Wanted access)
            throws InterruptedException {
        DriveWalk walk = new DriveWalk(graph, driveId, pass, most, versions, access);
        walk.delta.walk((page, json) -> {
            try (WalkTasks tasks = walk.context.tasks()) {
                for (JsonNode item : json.path(VALUE)) {
                    walk.item(tasks, page, item);
                }
                tasks.join();
            }
        });
        if (walk.level == Access.Level.FILES && !walk.delta.whole()) {
            Sweep.run(graph, driveId, pass, walk.urls);
        } else {
            // a pass that lists the drive reads every permission, and below the level files none is swept
            Sweep.forget(graph, driveId, walk.level);
        }
    }

    // a document of a file: its key, the records of its parts and its fate, and where its next parts are
    private record Document(String key, String parts, String part, String gone, String skipped, String partsAt,
                            String url, long size) {

        static Document content(String position, String url, long size) {
            return new Document("content", "content-parts", "content-part", "content-gone", "content-skipped",
                    position + "/part/", url, size);
        }

        static Document version(String position, String url, String id, long size) {
            return new Document("version/" + id, "version-parts/" + id, "version-part", "version-gone/" + id,
                    "version-skipped/" + id, position + "/version/" + id + "/part/", url, size);
        }
    }

    // an item of a page: its entry, and a file's documents, fetched at once with the other items' or, when one of
    // them is stored in parts, here, so that its parts follow it
    private void item(WalkTasks tasks, Answer page, JsonNode item) throws InterruptedException {
        String id = item.path("id").asText();
        boolean deleted = item.has("deleted");
        String version = deleted ? "deleted:" + pass : Graph.tag(item);
        String position = "item:" + driveId + "/" + id + ":" + version;
        ObjectNode stored = item.deepCopy();
        stored.remove(Graph.DOWNLOAD_URL);
        StreamSlot slot = context.expect(position);
        slot.entry("item", Graph.bytes(stored), page);
        access(tasks, item, id, position, deleted);
        // repeated: asked for before in this run. A position a run before wrote in the pass is a place as it was
        // then, not repeated: a resumed run downloads the file again and asks for its parts again, which dc does not
        // write twice
        String at = DRIVES + driveId + "/items/" + id;
        if (slot.repeated() || deleted || !item.has("file")) {
            slot.done();
            return;
        }
        if (most == 0) {
            withoutContent(slot, at, position);
            return;
        }
        List<Document> documents = new ArrayList<>();
        documents.add(Document.content(position, at + "/content", item.path("size").asLong()));
        if (versions && !versions(slot, at, position, documents)) {
            slot.done();
            return;
        }
        if (documents.stream().anyMatch(document -> document.size() <= most
                && document.size() > context.maxBodyBytes())) {
            for (Document document : documents) {
                store(slot, document, true);
            }
            slot.done();
            return;
        }
        tasks.fork(() -> {
            for (Document document : documents) {
                store(slot, document, false);
            }
            slot.done();
        });
    }

    // who has access to an item, at the place after its own: at files every item a delta gives (a deleted one gets a
    // record), at libraries the root, when the drive is listed from its start or Graph marks its sharing changed
    private void access(WalkTasks tasks, JsonNode item, String id, String position, boolean deleted)
            throws InterruptedException {
        if (level == Access.Level.NONE || level == Access.Level.LIBRARIES && !item.has("root")) {
            return;
        }
        if (deleted) {
            Access.gone(context, position);
            return;
        }
        boolean marked = Access.changed(item);
        if (level == Access.Level.LIBRARIES && !delta.whole() && !marked) {
            return;
        }
        if (marked && !delta.whole() && item.has("folder")) {
            // Graph does not say whether the items below a folder whose sharing changed are marked: the drive's
            // permissions are read again for each of them, after the delta
            delta.keep(Sweep.OWED, pass);
        }
        Access.store(context, tasks, graph, DRIVES + driveId + "/items/" + id, position, urls);
    }

    // files none: no document, but versions all still stores the list of versions, which needs no download
    private void withoutContent(StreamSlot slot, String at, String position) throws InterruptedException {
        if (versions) {
            versions(slot, at, position, new ArrayList<>());
        }
        slot.done();
    }

    // with versions all: the file's versions under versions, and each previous version new to this pass among its
    // documents; false when the file is gone
    private boolean versions(StreamSlot slot, String at, String position, List<Document> documents)
            throws InterruptedException {
        Answer listing = graph.get(at + "/versions");
        if (listing.status() == 404) {
            slot.record("versions-gone", "{}".getBytes(StandardCharsets.UTF_8));
            return false;
        }
        if (listing.status() != 200) {
            throw Graph.failed(Codes.REFUSED, "the versions of a file", listing);
        }
        JsonNode all = Graph.json(listing);
        // a version's download URL is pre-authenticated, a credential while it lasts: never stored
        for (JsonNode version : all.path(VALUE)) {
            if (version instanceof ObjectNode object) {
                object.remove(Graph.DOWNLOAD_URL);
            }
        }
        slot.entry("versions", Graph.bytes(all), listing);
        Instant after = delta.changedAfter();
        JsonNode value = all.path(VALUE);
        // the first is the current version, whose bytes are the content
        for (int n = 1; n < value.size(); n++) {
            JsonNode version = value.get(n);
            String versionId = version.path("id").asText();
            Instant modified = DeltaPart.instant(Graph.text(version, "lastModifiedDateTime"));
            if (!delta.whole() && after != null && modified != null && !modified.isAfter(after)) {
                continue;
            }
            documents.add(Document.version(position, at + "/versions/" + versionId + "/content", versionId,
                    version.path("size").asLong()));
        }
        return true;
    }

    // a document: whole, in parts when the walk may ask for places of its own, or a record of why not
    private void store(StreamSlot slot, Document document, boolean inParts) throws InterruptedException {
        if (document.size() > most) {
            slot.record(document.skipped(), skipped(document.size(), most));
            return;
        }
        try (Download download = context.download(Ask.get(document.url()))) {
            if (download.status() == 404) {
                slot.record(document.gone(), "{}".getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (download.status() != 200) {
                throw new WalkFailedException(Codes.REFUSED + ": the request for a document of a file returned "
                        + download.status());
            }
            if (download.size() > most) {
                slot.record(document.skipped(), skipped(download.size(), most));
                return;
            }
            int parts = download.parts();
            if (parts > 1 && !inParts) {
                // the document grew past one message since its size was given: its parts would follow other items
                slot.record(document.skipped(), skipped(download.size(), context.maxBodyBytes()));
                return;
            }
            slot.document(document.key(), download.part(0));
            if (parts > 1) {
                ObjectNode sizes = Graph.object();
                sizes.put("size", download.size());
                sizes.put("parts", parts);
                slot.record(document.parts(), Graph.bytes(sizes));
                for (int n = 1; n < parts; n++) {
                    StreamSlot next = context.expect(document.partsAt() + n);
                    next.document(document.key(), download.part(n));
                    ObjectNode of = Graph.object();
                    of.put("part", n);
                    of.put("parts", parts);
                    next.record(document.part(), Graph.bytes(of));
                    next.done();
                }
            }
        }
    }

    private static byte[] skipped(long size, long most) {
        ObjectNode sizes = Graph.object();
        sizes.put("size", size);
        sizes.put("most", most);
        return Graph.bytes(sizes);
    }
}
