package io.descoped.dc.test.connector;

import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The made-up catalog the test connector {@code catalog 1} reads ({@link CatalogConnector}), which a test lays out
 * and changes between runs, and which answers the requests of the scripted source ({@link #answer}). It is the
 * catalog's whole protocol:
 * <ul>
 * <li>{@code GET /shelves}: every shelf, {@code {"shelves": [{"id": ..., "title": ...}]}}, the newest first.</li>
 * <li>{@code GET /shelves/<id>/books}: the shelf's books that are not deleted, sorted by id, {@link #pageSize} a page,
 * {@code {"books": [...], "next": <link>}}, the last page with {@code "cursor": <link>} in place of {@code next}: the
 * link of the changes after the listing.</li>
 * <li>{@code GET <cursor>}: the books changed after the listing or the changes before, in the order they changed,
 * the deleted ones as {@code {"id": ..., "deleted": true}}, paged as a listing.</li>
 * <li>A link given before the shelf was expired ({@link #expire}) is answered {@code 410}: the catalog has started
 * the shelf over, and a reader lists it again.</li>
 * <li>{@code GET /shelves/<id>/books/<book>/content}: the book's bytes; {@code .../pages}: its pages as text. A book
 * that is gone is answered {@code 404}.</li>
 * </ul>
 * A book is {@code {"id": ..., "version": n, "size": n}}. Each change is numbered, and a link holds the number of the
 * last change it lists ({@code upto}), so a listing gives the same pages however long it takes.
 */
public final class CatalogSource {

    private static final Pattern SHELVES = Pattern.compile("(/tags/[^/]+)?/shelves");
    private static final Pattern BOOKS = Pattern.compile("/shelves/([^/]+)/books");
    private static final Pattern CHANGES = Pattern.compile("/shelves/([^/]+)/changes");
    private static final Pattern BOOK = Pattern.compile("/shelves/([^/]+)/books/([^/]+)/(content|pages)");

    private final TreeMap<String, Shelf> shelves = new TreeMap<>();
    private final Set<String> ever = new HashSet<>();
    // the books given again on the page after their own, as shelf/id
    private final Set<String> again = new HashSet<>();
    private long changes;
    private int pageSize = 2;

    /**
     * An empty catalog, two books a page.
     */
    public CatalogSource() {
        // a test lays it out
    }

    private static final class Shelf {
        private final String id;
        private String title;
        private long expired = -1;
        private final TreeMap<String, Book> books = new TreeMap<>();

        Shelf(String id, String title) {
            this.id = id;
            this.title = title;
        }
    }

    private record Book(String id, long version, int size, long changed, boolean deleted) {
    }

    /**
     * Sets how many books a page holds.
     *
     * @param size the books of a page, at least 1
     * @return this catalog
     */
    public synchronized CatalogSource pageSize(int size) {
        if (size < 1) {
            throw new IllegalArgumentException("A page holds a book at least");
        }
        this.pageSize = size;
        return this;
    }

    /**
     * Adds a shelf, or gives one another title.
     *
     * @param id    the shelf's id
     * @param title its title
     * @return this catalog
     */
    public synchronized CatalogSource shelf(String id, String title) {
        Shelf shelf = shelves.get(id);
        if (shelf == null) {
            shelves.put(id, new Shelf(id, title));
            ever.add(id);
        } else {
            shelf.title = title;
        }
        return this;
    }

    /**
     * Adds a book to a shelf, or a new version of it, with content of a size.
     *
     * @param shelf the shelf's id, which must exist
     * @param id    the book's id
     * @param size  the bytes of its content
     * @return this catalog
     */
    public synchronized CatalogSource book(String shelf, String id, int size) {
        Shelf on = require(shelf);
        Book before = on.books.get(id);
        long version = before == null ? 1 : before.version() + 1;
        on.books.put(id, new Book(id, version, size, ++changes, false));
        return this;
    }

    /**
     * Deletes a book.
     *
     * @param shelf the shelf's id
     * @param id    the book's id, which must be on the shelf
     * @return this catalog
     */
    public synchronized CatalogSource delete(String shelf, String id) {
        Shelf on = require(shelf);
        Book before = on.books.get(id);
        if (before == null || before.deleted()) {
            throw new IllegalArgumentException("No book " + id + " on the shelf " + shelf);
        }
        on.books.put(id, new Book(id, before.version(), before.size(), ++changes, true));
        return this;
    }

    /**
     * Removes a shelf with its books.
     *
     * @param id the shelf's id
     * @return this catalog
     */
    public synchronized CatalogSource removeShelf(String id) {
        require(id);
        shelves.remove(id);
        return this;
    }

    /**
     * Starts a shelf over: every link of it given before now is answered {@code 410}.
     *
     * @param id the shelf's id
     * @return this catalog
     */
    public synchronized CatalogSource expire(String id) {
        require(id).expired = ++changes;
        return this;
    }

    /**
     * Whether the catalog has had a shelf, now or before it was removed.
     *
     * @param id the shelf's id
     * @return whether it has
     */
    public synchronized boolean everHad(String id) {
        return ever.contains(id);
    }

    /**
     * The ids of the shelves, sorted.
     *
     * @return the ids
     */
    public synchronized List<String> shelves() {
        return List.copyOf(shelves.keySet());
    }

    /**
     * The title of a shelf.
     *
     * @param id the shelf's id
     * @return the title
     */
    public synchronized String title(String id) {
        return require(id).title;
    }

    /**
     * The books of a shelf as a listing gives them now: those not deleted, sorted by id, each as
     * {@code id:version:size}.
     *
     * @param shelf the shelf's id
     * @return the books
     */
    public synchronized List<String> books(String shelf) {
        return given(require(shelf), require(shelf).books.values().stream().filter(book -> !book.deleted()).toList())
                .stream().map(book -> book.id() + ":" + book.version() + ":" + book.size()).toList();
    }

    /**
     * The books of a shelf changed after a change, in the order they changed, each as {@code id:version:size}, or
     * {@code id:deleted} for one deleted.
     *
     * @param shelf the shelf's id
     * @param after the number of the change, as {@link #changes()} gave it
     * @return the books
     */
    public synchronized List<String> changedAfter(String shelf, long after) {
        return given(require(shelf), changed(require(shelf), after, changes)).stream()
                .map(book -> book.deleted() ? book.id() + ":deleted" : book.id() + ":" + book.version() + ":"
                        + book.size()).toList();
    }

    /**
     * Gives a book of a shelf again on the page after its own, in every listing and every list of changes that holds
     * it, as a source's list of changes may give an item more than once. A book on the last page is given again at
     * the end.
     *
     * @param shelf the shelf's id
     * @param id    the book's id
     * @return this catalog
     */
    public synchronized CatalogSource again(String shelf, String id) {
        again.add(shelf + "/" + id);
        return this;
    }

    // a list of books as the catalog gives it: each book given again a page after its own
    private List<Book> given(Shelf shelf, List<Book> books) {
        List<Book> given = new ArrayList<>();
        for (int at = 0; at < books.size(); at++) {
            given.add(books.get(at));
            int back = at - pageSize;
            if (back >= 0 && again.contains(shelf.id + "/" + books.get(back).id())) {
                given.add(books.get(back));
            }
        }
        for (int back = Math.max(0, books.size() - pageSize); back < books.size(); back++) {
            if (again.contains(shelf.id + "/" + books.get(back).id())) {
                given.add(books.get(back));
            }
        }
        return given;
    }

    /**
     * Whether links of a shelf given at a change are answered {@code 410}.
     *
     * @param shelf the shelf's id
     * @param at    the number of the change
     * @return whether they are
     */
    public synchronized boolean expiredAfter(String shelf, long at) {
        return require(shelf).expired > at;
    }

    /**
     * The number of the last change.
     *
     * @return the number
     */
    public synchronized long changes() {
        return changes;
    }

    /**
     * The answer to a request of the scripted source.
     *
     * @param request the request
     * @return the answer
     */
    public synchronized Answer answer(Received request) {
        String path = request.path();
        if (!"GET".equals(request.method())) {
            return Answer.json(405, "{\"error\": \"method\"}");
        }
        if (SHELVES.matcher(path).matches()) {
            List<String> listed = new ArrayList<>();
            shelves.descendingMap().values().forEach(shelf -> listed.add("{\"id\": \"" + shelf.id
                    + "\", \"title\": \"" + shelf.title + "\"}"));
            return Answer.json("{\"shelves\": [" + String.join(", ", listed) + "]}");
        }
        Matcher book = BOOK.matcher(path);
        if (book.matches()) {
            return content(book.group(1), book.group(2), book.group(3));
        }
        Matcher books = BOOKS.matcher(path);
        if (books.matches()) {
            Shelf shelf = shelves.get(books.group(1));
            if (shelf == null) {
                return Answer.json(404, "{\"error\": \"shelf\"}");
            }
            long upto = number(request.query("upto"), changes);
            if (upto < shelf.expired) {
                return Answer.json(410, "{\"error\": \"reset\"}");
            }
            List<Book> live = given(shelf, shelf.books.values().stream().filter(each -> !each.deleted()).toList());
            String link = "/shelves/" + shelf.id + "/books?upto=" + upto + "&page=";
            return page(live, (int) number(request.query("page"), 0), link,
                    "/shelves/" + shelf.id + "/changes?since=" + upto);
        }
        Matcher changed = CHANGES.matcher(path);
        if (changed.matches()) {
            Shelf shelf = shelves.get(changed.group(1));
            if (shelf == null) {
                return Answer.json(404, "{\"error\": \"shelf\"}");
            }
            long since = number(request.query("since"), 0);
            long upto = number(request.query("upto"), changes);
            if (since < shelf.expired || upto < shelf.expired) {
                return Answer.json(410, "{\"error\": \"reset\"}");
            }
            String link = "/shelves/" + shelf.id + "/changes?since=" + since + "&upto=" + upto + "&page=";
            return page(given(shelf, changed(shelf, since, upto)), (int) number(request.query("page"), 0), link,
                    "/shelves/" + shelf.id + "/changes?since=" + upto);
        }
        return Answer.json(404, "{\"error\": \"path\"}");
    }

    private Answer content(String shelfId, String bookId, String what) {
        Shelf shelf = shelves.get(shelfId);
        Book book = shelf == null ? null : shelf.books.get(bookId);
        if (book == null || book.deleted()) {
            return Answer.json(404, "{\"error\": \"book\"}");
        }
        if ("pages".equals(what)) {
            return Answer.text(200, "The pages of " + bookId + ", version " + book.version());
        }
        return new Answer(200, "application/octet-stream",
                content(book.version(), book.size()).getBytes(StandardCharsets.US_ASCII), Duration.ZERO);
    }

    // the books changed after a change, to another, in the order they changed
    private static List<Book> changed(Shelf shelf, long since, long upto) {
        return shelf.books.values().stream().filter(book -> book.changed() > since && book.changed() <= upto)
                .sorted(Comparator.comparingLong(Book::changed).thenComparing(Book::id)).toList();
    }

    private Answer page(List<Book> all, int page, String link, String cursor) {
        int from = Math.min(page * pageSize, all.size());
        int to = Math.min(from + pageSize, all.size());
        List<String> books = new ArrayList<>();
        for (Book each : all.subList(from, to)) {
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("id", "\"" + each.id() + "\"");
            if (each.deleted()) {
                fields.put("deleted", "true");
            } else {
                fields.put("version", each.version());
                fields.put("size", each.size());
            }
            List<String> written = new ArrayList<>();
            fields.forEach((name, value) -> written.add("\"" + name + "\": " + value));
            books.add("{" + String.join(", ", written) + "}");
        }
        String tail = to < all.size() ? "\"next\": \"" + link + (page + 1) + "\"" : "\"cursor\": \"" + cursor + "\"";
        return Answer.json("{\"books\": [" + String.join(", ", books) + "], " + tail + "}");
    }

    private static long number(String text, long otherwise) {
        return text == null ? otherwise : Long.parseLong(text);
    }

    private Shelf require(String id) {
        Shelf shelf = shelves.get(id);
        if (shelf == null) {
            throw new IllegalArgumentException("No shelf " + id);
        }
        return shelf;
    }

    /**
     * The bytes of a book's content as the catalog gives them.
     *
     * @param version the book's version
     * @param size    the size
     * @return the bytes, as text
     */
    public static String content(long version, int size) {
        byte[] bytes = new byte[size];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) ('a' + (version + i) % 26);
        }
        return new String(bytes, StandardCharsets.US_ASCII);
    }
}
