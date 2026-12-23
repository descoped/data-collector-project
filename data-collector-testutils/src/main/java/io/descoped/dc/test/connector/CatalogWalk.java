package io.descoped.dc.test.connector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.connector.Answer;
import io.descoped.dc.api.connector.Ask;
import io.descoped.dc.api.connector.PartChanges;
import io.descoped.dc.api.connector.StreamSlot;
import io.descoped.dc.api.connector.Walk;
import io.descoped.dc.api.connector.WalkContext;
import io.descoped.dc.api.connector.WalkFailedException;
import io.descoped.dc.api.connector.WalkTasks;
import io.descoped.dc.api.grammar.Line;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.connector.Connector;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.TreeMap;

/**
 * The walk of the test connector {@code catalog 1} ({@link CatalogConnector}) over the catalog of
 * {@link CatalogSource}, on the plug-in API alone, as a connector walks a source:
 * <ol>
 * <li>It lists the shelves and takes those its text names, sorted by id.</li>
 * <li>Each shelf is a part, {@code shelf:<id>}, walked one at a time: its record, {@code shelf:<id>:<hash>}, when the
 * shelf is new or changed; then its books, page by page, each page a batch, committed with the link of the next page,
 * or, at the last page, with the cursor of the changes after it. A shelf whose pass ended is passed over; one in the
 * pass goes on at its next page; one of an earlier pass asks for the changes since its cursor.</li>
 * <li>A book is {@code book:<shelf>/<id>:<version>} with the book under {@code book}; its content under
 * {@code content} (or a record {@code content-skipped} when it is larger than the text's most, {@code content-gone}
 * when it is gone), and its pages under {@code pages} with the line {@code pages}, both fetched at once; the pages
 * with the login the line names, at the origin it names ({@code pages with auth name at "origin"}), when it names
 * one. A deleted
 * book is {@code book:<shelf>/<id>:deleted:<pass>}.</li>
 * <li>A link the catalog answers {@code 410} starts the shelf over ({@code catalog.reset}): it is listed again from
 * its start; a second in a run fails the walk.</li>
 * <li>A shelf the state has and the catalog no longer lists is gone: a record at {@code shelf:<id>:gone:<pass>}, and
 * its part is removed.</li>
 * </ol>
 * The line {@code tag(...)} sends its value as the header {@code X-Catalog-Tag} with every request, and lists the
 * shelves at {@code /tags/<tag>/shelves}, so a value of the configuration goes into a URL's path too.
 */
final class CatalogWalk implements Walk {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PART = "shelf:";
    private static final long MB = 1L << 20;
    private static final long DEFAULT_MB = 250;
    private static final String TAG = "X-Catalog-Tag";

    private final Connector connector;

    CatalogWalk(Connector connector) {
        this.connector = connector;
    }

    // what the text says: the shelves, the books of a shelf, the pages, the most of a file
    private record Wanted(Set<String> shelves, Set<String> books, boolean pages, String pagesLogin,
                          String pagesOrigin, long most, Value tag) {
    }

    @Override
    public void run(WalkContext context) throws InterruptedException {
        Wanted wanted = wanted(context);
        Answer listing = send(context, wanted, wanted.tag() == null ? "/shelves"
                : "/tags/" + context.fill(wanted.tag()) + "/shelves");
        if (listing.status() != 200) {
            throw new WalkFailedException("The catalog responded to the shelves request with " + listing.status());
        }
        TreeMap<String, JsonNode> shelves = new TreeMap<>();
        for (JsonNode shelf : read(listing).path("shelves")) {
            String id = shelf.path("id").asText();
            if (wanted.shelves() == null || wanted.shelves().contains(id)) {
                shelves.put(id, shelf);
            }
        }
        long pass = context.state().pass();
        for (JsonNode shelf : shelves.values()) {
            shelf(context, wanted, listing, shelf, pass);
        }
        for (String part : context.state().parts()) {
            String id = part.startsWith(PART) ? part.substring(PART.length()) : null;
            if (id != null && !shelves.containsKey(id)) {
                StreamSlot gone = context.expect(PART + id + ":gone:" + pass);
                gone.record("gone", ("{\"shelf\": \"" + id + "\"}").getBytes(StandardCharsets.UTF_8));
                gone.done();
                context.commit(PartChanges.none().remove(part));
            }
        }
    }

    // a shelf: its record when it changed, then its books from where its state says
    private void shelf(WalkContext context, Wanted wanted, Answer listing, JsonNode shelf, long pass)
            throws InterruptedException {
        String id = shelf.path("id").asText();
        String part = PART + id;
        JsonNode state = context.state().part(part).map(CatalogWalk::read).orElse(null);
        boolean inPass = state != null && state.path("pass").asLong() == pass;
        if (inPass && state.path("ended").asBoolean()) {
            return;
        }
        String start = "/shelves/" + id + "/books";
        String url = inPass ? state.path("next").asText() : state == null ? start : state.path("cursor").asText();
        String hash = hash(shelf.toString());
        if (state == null || !hash.equals(state.path("hash").asText())) {
            StreamSlot shelfRecord = context.expect(PART + id + ":" + hash);
            shelfRecord.entry("shelf", shelf.toString().getBytes(StandardCharsets.UTF_8), listing);
            shelfRecord.done();
        }
        boolean restarted = false;
        while (true) {
            Answer page = send(context, wanted, url);
            if (page.status() == 410) {
                if (restarted) {
                    throw new WalkFailedException("The catalog restarted the shelf twice in a run");
                }
                context.restarted(part, CatalogConnector.RESET);
                restarted = true;
                url = start;
                continue;
            }
            if (page.status() != 200) {
                throw new WalkFailedException("The catalog responded to a shelf page request with " + page.status());
            }
            JsonNode books = read(page);
            try (WalkTasks tasks = context.tasks()) {
                for (JsonNode book : books.path("books")) {
                    book(context, wanted, tasks, page, id, book, pass);
                }
                tasks.join();
            }
            String next = books.path("next").isTextual() ? books.get("next").asText() : null;
            ObjectNode now = JSON.createObjectNode();
            now.put("pass", pass);
            now.put("hash", hash);
            now.put("ended", next == null);
            if (next != null) {
                now.put("next", next);
            } else {
                now.put("cursor", books.path("cursor").asText());
            }
            context.commit(PartChanges.none().put(part, now.toString()));
            if (next == null) {
                return;
            }
            url = next;
        }
    }

    // a book of a page: its entry, and its content and pages fetched at once
    private void book(WalkContext context, Wanted wanted, WalkTasks tasks, Answer page, String shelf, JsonNode book,
                      long pass) {
        String id = book.path("id").asText();
        if (wanted.books() != null && !wanted.books().contains(id)) {
            return;
        }
        boolean deleted = book.path("deleted").asBoolean();
        String position = "book:" + shelf + "/" + id + ":" + (deleted ? "deleted:" + pass
                : book.path("version").asText());
        StreamSlot slot = context.expect(position);
        slot.entry("book", book.toString().getBytes(StandardCharsets.UTF_8), page);
        // a book the pass has: nothing is fetched again
        if (slot.repeated() || deleted || wanted.most() == 0 && !wanted.pages()) {
            slot.done();
            return;
        }
        String at = "/shelves/" + shelf + "/books/" + id;
        tasks.fork(() -> {
            if (wanted.most() > 0) {
                long size = book.path("size").asLong();
                long most = Math.min(wanted.most(), context.maxBodyBytes());
                if (size > most) {
                    slot.record("content-skipped", ("{\"size\": " + size + ", \"most\": " + most + "}")
                            .getBytes(StandardCharsets.UTF_8));
                } else {
                    Answer content = send(context, wanted, at + "/content");
                    if (content.status() == 404) {
                        slot.record("content-gone", "{}".getBytes(StandardCharsets.UTF_8));
                    } else if (content.status() == 200) {
                        slot.document("content", content);
                    } else {
                        throw new WalkFailedException("The catalog responded to a book content request with "
                                + content.status());
                    }
                }
            }
            if (wanted.pages()) {
                Answer pages = send(context, wanted, (wanted.pagesLogin() == null ? "" : wanted.pagesOrigin()) + at
                        + "/pages", wanted.pagesLogin());
                if (pages.status() == 200) {
                    slot.document("pages", pages);
                }
            }
            slot.done();
        });
    }

    private static Answer send(WalkContext context, Wanted wanted, String url) throws InterruptedException {
        return send(context, wanted, url, null);
    }

    // an ask with the block's login, or with the login the text named for it
    private static Answer send(WalkContext context, Wanted wanted, String url, String login)
            throws InterruptedException {
        Ask ask = login == null ? Ask.get(url) : Ask.get(url).withLogin(login);
        if (wanted.tag() != null) {
            ask = ask.header(TAG, context.fill(wanted.tag()));
        }
        return context.send(ask);
    }

    private Wanted wanted(WalkContext context) {
        Set<String> shelves = null;
        Set<String> books = null;
        boolean pages = false;
        String pagesLogin = null;
        String pagesOrigin = null;
        long most = DEFAULT_MB * MB;
        Value tag = null;
        for (Line line : connector.lines()) {
            switch (line.word()) {
                case "shelves" -> {
                    if (!line.has("all")) {
                        shelves = new LinkedHashSet<>();
                        for (Value shelf : line.texts("shelf")) {
                            shelves.add(context.fill(shelf));
                        }
                    }
                    for (Line inner : line.lines()) {
                        if (inner.word().equals("books") && !inner.has("all")) {
                            books = new LinkedHashSet<>(inner.names("book"));
                        } else if (inner.word().equals("pages")) {
                            pages = true;
                            if (inner.has("with")) {
                                pagesLogin = inner.login("login");
                                pagesOrigin = context.fill(inner.text("origin"));
                            }
                        }
                    }
                }
                case "files" -> most = line.has("none") ? 0 : line.number("most") * MB;
                case "tag" -> tag = line.text("tag");
                default -> {
                    // every: how often the catalog is read again is the operator's schedule
                }
            }
        }
        return new Wanted(shelves, books, pages, pagesLogin, pagesOrigin, most, tag);
    }

    private static JsonNode read(Answer answer) {
        try {
            return JSON.readTree(answer.body());
        } catch (IOException e) {
            throw new WalkFailedException("The catalog returned a response that is not JSON", e);
        }
    }

    private static JsonNode read(String state) {
        try {
            return JSON.readTree(state);
        } catch (IOException e) {
            throw new WalkFailedException("A part of the state is not JSON", e);
        }
    }

    // 16 hex digits of SHA-256
    private static String hash(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("The JDK has no SHA-256", e);
        }
    }
}
