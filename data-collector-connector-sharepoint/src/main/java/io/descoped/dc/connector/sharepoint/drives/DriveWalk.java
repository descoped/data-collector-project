package io.descoped.dc.connector.sharepoint.drives;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.connector.Answer;
import io.descoped.dc.api.connector.Ask;
import io.descoped.dc.api.connector.Download;
import io.descoped.dc.api.connector.PartChanges;
import io.descoped.dc.api.connector.StreamSlot;
import io.descoped.dc.api.connector.WalkContext;
import io.descoped.dc.api.connector.WalkFailedException;
import io.descoped.dc.api.connector.WalkTasks;
import io.descoped.dc.connector.sharepoint.graph.Codes;
import io.descoped.dc.connector.sharepoint.graph.Graph;
import io.descoped.dc.connector.sharepoint.graph.Parts;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * A drive's part of a pass: its delta, page by page, each page a batch committed with the drive's next link, or at the
 * last page its delta link, which the next pass starts from.
 * <ul>
 * <li>The state of the part ({@code drive:{driveId}}): {@code pass}, {@code link}, {@code ended} (whether the link is
 * a delta link) and {@code since}, when the pass of the link began, by Graph's clock (the {@code Date} of its first
 * answer). A part this pass ended is passed over; one in this pass goes on at its link; one of an earlier pass asks
 * for the changes since its delta link; one with no state lists the drive from its start.</li>
 * <li>Each item of a page is an entry at {@code item:{driveId}/{itemId}:{eTag}}, with the item as Graph gave it under
 * {@code item}, less {@code @microsoft.graph.downloadUrl}, a credential; a deleted item is at
 * {@code item:{driveId}/{itemId}:deleted:{pass}}. An item Graph gives twice in a pass with the same eTag is written
 * once, by dc's rule, and its content is not downloaded again ({@link StreamSlot#repeated()}).</li>
 * <li>A file's content is downloaded through {@code /content}, whose redirect to the file's host dc follows, without
 * the login: under {@code content}, as it came. A file above the text's most gets a record {@code content-skipped}; a
 * file larger than one message of the store is stored in parts, the first under the item, each next one at
 * {@code {position}/part/{n}}; a file gone before its download gets a record {@code content-gone}.</li>
 * <li>A delta link Graph answers {@code 410} is asked again from a time, ten minutes before {@code since}, which
 * SharePoint takes; when that is refused too, the drive is listed again from its start
 * ({@code sharepoint.resync}). A second in a run fails the walk. Graph's {@code Location} is never followed.</li>
 * </ul>
 */
public final class DriveWalk {

    private static final Duration BEFORE_SINCE = Duration.ofMinutes(10);

    private final Graph graph;
    private final WalkContext context;
    private final String driveId;
    private final String part;
    private final long pass;
    private final long most;

    private DriveWalk(Graph graph, String driveId, long pass, long most) {
        this.graph = graph;
        this.context = graph.context();
        this.driveId = driveId;
        this.part = Parts.drive(driveId);
        this.pass = pass;
        this.most = most;
    }

    /**
     * Walks a drive's part of a pass.
     *
     * @param graph   Graph
     * @param driveId the drive
     * @param pass    the pass
     * @param most    the most bytes of a file whose content is stored, {@link Long#MAX_VALUE} for every file, 0 for
     *                none
     * @throws InterruptedException when the run was stopped
     */
    public static void walk(Graph graph, String driveId, long pass, long most) throws InterruptedException {
        new DriveWalk(graph, driveId, pass, most).walk();
    }

    private void walk() throws InterruptedException {
        JsonNode state = context.state().part(part).map(Graph::json).orElse(null);
        boolean inPass = state != null && state.path("pass").asLong() == pass;
        if (inPass && state.path("ended").asBoolean()) {
            return;
        }
        String start = "/drives/" + driveId + "/root/delta";
        String url = state == null ? start : state.path("link").asText(start);
        boolean fromDeltaLink = state != null && !inPass;
        String sinceBefore = state == null ? null : Graph.text(state, "since");
        String since = inPass ? sinceBefore : null;
        boolean triedTime = false;
        boolean restarted = false;
        while (true) {
            Answer page = graph.get(url);
            if (page.status() == 410) {
                Instant time = instant(sinceBefore);
                if (fromDeltaLink && !triedTime && time != null) {
                    url = start + "?token=" + DateTimeFormatter.ISO_INSTANT.format(time.minus(BEFORE_SINCE));
                    triedTime = true;
                    continue;
                }
                if (restarted) {
                    throw Graph.failed(Codes.RESYNC, "a drive's delta, listed again from its start,", page);
                }
                context.restarted(part, Codes.RESYNC);
                restarted = true;
                fromDeltaLink = false;
                since = null;
                url = start;
                continue;
            }
            if (page.status() != 200) {
                throw Graph.failed(Codes.REFUSED, "a page of a drive's delta", page);
            }
            if (since == null) {
                since = page.header("Date").map(DriveWalk::date).orElse(null);
            }
            JsonNode json = Graph.json(page);
            try (WalkTasks tasks = context.tasks()) {
                for (JsonNode item : json.path("value")) {
                    item(tasks, page, item);
                }
                tasks.join();
            }
            String next = Graph.text(json, Graph.NEXT_LINK);
            String delta = Graph.text(json, Graph.DELTA_LINK);
            if (next == null && delta == null) {
                throw new WalkFailedException(Codes.NO_LINK + ": a page of a drive's delta has neither a next link"
                        + " nor a delta link");
            }
            ObjectNode now = Graph.object();
            now.put("pass", pass);
            now.put("link", next != null ? next : delta);
            now.put("ended", next == null);
            if (since != null) {
                now.put("since", since);
            }
            context.commit(PartChanges.none().put(part, now.toString()));
            if (next == null) {
                return;
            }
            url = next;
        }
    }

    // an item of a page: its entry, and a file's content, downloaded at once with the other items' or, for a file
    // larger than one message, here, so that its parts follow it
    private void item(WalkTasks tasks, Answer page, JsonNode item) throws InterruptedException {
        String id = item.path("id").asText();
        boolean deleted = item.has("deleted");
        String eTag = Graph.text(item, "eTag");
        String version = deleted ? "deleted:" + pass
                : eTag != null ? eTag.replace("\"", "") : Graph.hash(item);
        String position = "item:" + driveId + "/" + id + ":" + version;
        ObjectNode stored = item.deepCopy();
        stored.remove(Graph.DOWNLOAD_URL);
        StreamSlot slot = context.expect(position);
        slot.entry("item", Graph.bytes(stored), page);
        // repeated: asked for before in this run. A position a run before wrote in the pass is a place as it was
        // then, not repeated: a resumed run downloads the file again and asks for its parts again, which dc does not
        // write twice
        if (slot.repeated() || deleted || !item.has("file") || most == 0) {
            slot.done();
            return;
        }
        long size = item.path("size").asLong();
        if (size > most) {
            slot.record("content-skipped", skipped(size, most));
            slot.done();
            return;
        }
        String content = "/drives/" + driveId + "/items/" + id + "/content";
        if (size > context.maxBodyBytes()) {
            try (Download download = context.download(Ask.get(content))) {
                store(slot, position, download, true);
            }
            slot.done();
            return;
        }
        tasks.fork(() -> {
            try (Download download = context.download(Ask.get(content))) {
                store(slot, position, download, false);
            }
            slot.done();
        });
    }

    // a file's content: whole, in parts when the walk may ask for places of its own, or a record of why not
    private void store(StreamSlot slot, String position, Download download, boolean inParts) {
        if (download.status() == 404) {
            slot.record("content-gone", "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return;
        }
        if (download.status() != 200) {
            throw new WalkFailedException(Codes.REFUSED + ": the content of a file was answered with "
                    + download.status());
        }
        if (download.size() > most) {
            slot.record("content-skipped", skipped(download.size(), most));
            return;
        }
        int parts = download.parts();
        if (parts > 1 && !inParts) {
            // the file grew past one message since the delta gave its size: its parts would follow other items
            slot.record("content-skipped", skipped(download.size(), context.maxBodyBytes()));
            return;
        }
        slot.document("content", download.part(0));
        if (parts > 1) {
            ObjectNode record = Graph.object();
            record.put("size", download.size());
            record.put("parts", parts);
            slot.record("content-parts", Graph.bytes(record));
            for (int n = 1; n < parts; n++) {
                StreamSlot next = context.expect(position + "/part/" + n);
                next.document("content", download.part(n));
                ObjectNode of = Graph.object();
                of.put("part", n);
                of.put("parts", parts);
                next.record("content-part", Graph.bytes(of));
                next.done();
            }
        }
    }

    private static byte[] skipped(long size, long most) {
        ObjectNode record = Graph.object();
        record.put("size", size);
        record.put("most", most);
        return Graph.bytes(record);
    }

    // an HTTP date as an instant in ISO 8601, or null
    private static String date(String header) {
        try {
            return DateTimeFormatter.ISO_INSTANT.format(ZonedDateTime.parse(header,
                    DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
        } catch (DateTimeParseException _) {
            return null;
        }
    }

    private static Instant instant(String iso) {
        if (iso == null) {
            return null;
        }
        try {
            return Instant.parse(iso);
        } catch (DateTimeParseException _) {
            return null;
        }
    }
}
