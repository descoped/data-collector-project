package io.descoped.dc.core;

import io.descoped.dc.core.CaseFault.Kind;
import io.descoped.dc.core.CaseShape.Accept;
import io.descoped.dc.core.CaseShape.Body;
import io.descoped.dc.core.CaseShape.Format;
import io.descoped.dc.core.CaseShape.Item;
import io.descoped.dc.core.CaseShape.Method;
import io.descoped.dc.core.CaseShape.Paging;
import io.descoped.dc.core.CaseShape.Requests;
import io.descoped.dc.core.CaseShape.Retry;
import io.descoped.dc.core.CaseShape.Split;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/**
 * What a case must have for a fault to hit it, where the fault hits, and which cases the comparison allows: the
 * rules of {@link CaseGenerator} and of the shrinking ({@link CaseShrinker}) in one place.
 */
final class CaseFaults {

    private CaseFaults() {
    }

    /**
     * The shape changed as little as a kind of fault needs: a document to refuse, an entry to hit, a rule to retry.
     *
     * @param shape  the shape
     * @param kind   the kind of fault
     * @param random the randomness of the case
     * @return the shape
     */
    static CaseShape prepare(CaseShape shape, Kind kind, SplittableRandom random) {
        CaseShape prepared = shape;
        switch (kind) {
            case MISSING_ITEMS -> prepared = jsonQuery(prepared);
            case DOCUMENT_STATUS, PAGE_OF_FAILURES -> prepared = withEntries(withDepth(prepared, 1), random);
            case ACCEPTED_STATUS -> prepared = withAccept(withEntries(withDepth(prepared, 1), random), random);
            case NESTED_STATUS -> prepared = withEntries(withDepth(prepared, 2 + random.nextInt(2)), random);
            case RETRIED_TO_SUCCESS, RETRIED_TO_FAILURE -> prepared = withRetry(withEntries(prepared, random), random);
            case ITEM_WITHOUT_KEY, STORE_REFUSES, ENTRY_LIMIT -> prepared = withEntries(prepared, random);
            default -> {
                // the shape needs nothing
            }
        }
        return prepared;
    }

    /**
     * Where a fault of a kind hits a shape that is prepared for it.
     *
     * @param shape  the shape
     * @param kind   the kind of fault
     * @param random the randomness of the case
     * @return the fault
     */
    static CaseFault place(CaseShape shape, Kind kind, SplittableRandom random) {
        int entries = shape.reachedEntries();
        int page = random.nextInt(shape.reachedPages());
        int position = entries == 0 ? 0 : 1 + random.nextInt(entries);
        return switch (kind) {
            case DOCUMENT_STATUS -> new CaseFault(kind, position,
                    shape.requests().accept() != Accept.CODES && random.nextBoolean() ? 404 : 500);
            case NESTED_STATUS -> new CaseFault(kind, position, 2 + random.nextInt(shape.item().depth() - 1));
            case ACCEPTED_STATUS, ITEM_WITHOUT_KEY, STORE_REFUSES -> new CaseFault(kind, position, 0);
            case RETRIED_TO_SUCCESS, RETRIED_TO_FAILURE -> new CaseFault(kind,
                    shape.requests().retry() == Retry.PAGE ? page : position, 1 + random.nextInt(3));
            case PAGE_OF_FAILURES -> new CaseFault(kind, shape.pageOf(position), 0);
            case STOP -> new CaseFault(kind, 1 + random.nextInt(requests(shape)), 0);
            case ENTRY_LIMIT -> new CaseFault(kind, position, random.nextInt(2));
            default -> new CaseFault(kind, page, 0);
        };
    }

    // about how many requests a run of the shape sends: its pages, one more, and the fetches of each entry
    private static int requests(CaseShape shape) {
        return shape.reachedPages() + 1 + shape.reachedEntries() * shape.item().depth();
    }

    // ---- what a shape is changed to ----

    static CaseShape jsonQuery(CaseShape shape) {
        return new CaseShape(Format.JSON, Split.QUERY, shape.key(), shape.paging(), shape.mark(), shape.pages(), -1,
                shape.item(), shape.requests(), shape.limits(), shape.threads());
    }

    static CaseShape withDepth(CaseShape shape, int depth) {
        Item item = shape.item();
        if (item.depth() >= depth) {
            return shape;
        }
        Item deeper = new Item(item.store(), item.state(), item.variable(), item.each(), depth, item.method(),
                item.body(), item.documentEach());
        return withItem(shape, deeper);
    }

    static CaseShape withItem(CaseShape shape, Item item) {
        return new CaseShape(shape.format(), shape.split(), shape.key(), shape.paging(), shape.mark(), shape.pages(),
                shape.bare(), item, shape.requests(), shape.limits(), shape.threads());
    }

    static CaseShape withRequests(CaseShape shape, Requests requests) {
        return new CaseShape(shape.format(), shape.split(), shape.key(), shape.paging(), shape.mark(), shape.pages(),
                shape.bare(), shape.item(), requests, shape.limits(), shape.threads());
    }

    static CaseShape withPages(CaseShape shape, List<Integer> pages, int bare) {
        return new CaseShape(shape.format(), shape.split(), shape.key(), shape.paging(), shape.mark(), pages, bare,
                shape.item(), shape.requests(), shape.limits(), shape.threads());
    }

    // at least one entry that a run reaches: on the first page, when it has none
    private static CaseShape withEntries(CaseShape shape, SplittableRandom random) {
        if (shape.reachedEntries() > 0) {
            return shape;
        }
        List<Integer> pages = new ArrayList<>(shape.pages());
        pages.set(0, 1 + random.nextInt(4));
        return withPages(shape, pages, shape.bare() == 0 ? -1 : shape.bare());
    }

    private static CaseShape withAccept(CaseShape shape, SplittableRandom random) {
        Requests requests = shape.requests();
        if (requests.accept() != Accept.NONE) {
            return shape;
        }
        return withRequests(shape, new Requests(requests.specificationHeader(), requests.functionHeader(),
                requests.baseVariable(), requests.retry(), random.nextBoolean() ? Accept.CODES : Accept.WHEN));
    }

    private static CaseShape withRetry(CaseShape shape, SplittableRandom random) {
        Requests requests = shape.requests();
        if (requests.retry() != Retry.NONE) {
            return shape;
        }
        // only a get retries while a status lasts (lower.retry-not-taken)
        Retry retry = shape.item().depth() > 0 && shape.item().method() == Method.GET && random.nextBoolean() ? Retry.DOCUMENT : Retry.PAGE;
        return withRequests(shape, new Requests(requests.specificationHeader(), requests.functionHeader(),
                requests.baseVariable(), retry, requests.accept()));
    }

    // ---- the cases allowed ----

    /**
     * Whether the generator and the shrinking allow a case: its shape is one the text and the source can make, and its
     * fault hits it.
     *
     * @param shape the shape
     * @param fault the fault
     * @return whether it is allowed
     */
    static boolean valid(CaseShape shape, CaseFault fault) {
        return validList(shape) && validItem(shape.item(), shape.format()) && validRequests(shape)
                && validFault(shape, fault);
    }

    private static boolean validList(CaseShape shape) {
        Paging paging = shape.paging();
        List<Integer> pages = shape.pages();
        if (pages.isEmpty() || pages.stream().anyMatch(entries -> entries < 0)) {
            return false;
        }
        if (paging == null) {
            return pages.size() == 1 && shape.bare() < 0;
        }
        return paging.readAhead() >= 1 && shape.split() == Split.QUERY && !shape.mark() && validBare(shape)
                && validCursor(paging, pages);
    }

    // a page without its items field: on a feed of JSON pages split by jq, walked by the number of the page, a page
    // without entries
    private static boolean validBare(CaseShape shape) {
        if (shape.bare() < 0) {
            return true;
        }
        boolean feed = !shape.paging().byPosition() && shape.format() == Format.JSON && shape.split() == Split.QUERY;
        return feed && shape.bare() < shape.pages().size() && shape.pages().get(shape.bare()) == 0;
    }

    // a cursor by the number of the page keeps the pages; a cursor by position has no page without entries
    private static boolean validCursor(Paging paging, List<Integer> pages) {
        return paging.byPosition() ? !pages.contains(0) : paging.keepPages();
    }

    private static boolean validItem(Item item, Format format) {
        boolean json = format == Format.JSON;
        boolean stores = item.store() || item.depth() > 0;
        boolean state = !item.state() || item.store();
        boolean each = !item.each() || json;
        boolean documentEach = !item.documentEach() || json && item.depth() > 0;
        return stores && state && each && documentEach && item.depth() >= 0 && item.depth() <= 3 && validRequest(item);
    }

    // a body only on a post or a put; without a document, a get without a body
    private static boolean validRequest(Item item) {
        boolean body = item.body() == Body.NONE || item.method() == Method.POST || item.method() == Method.PUT;
        boolean plain = item.method() == Method.GET && item.body() == Body.NONE;
        return body && (item.depth() > 0 || plain);
    }

    private static boolean validRequests(CaseShape shape) {
        Requests requests = shape.requests();
        int depth = shape.item().depth();
        boolean retry = requests.retry() != Retry.DOCUMENT || depth > 0 && shape.item().method() == Method.GET;
        boolean accept = requests.accept() == Accept.NONE || depth > 0;
        return retry && accept && shape.threads() >= 0;
    }

    private static boolean validFault(CaseShape shape, CaseFault fault) {
        boolean position = fault.at() >= 1 && fault.at() <= shape.reachedEntries();
        boolean page = fault.at() >= 0 && fault.at() < shape.reachedPages() && pageAnswered(shape, fault.at());
        int depth = shape.item().depth();
        return switch (fault.kind()) {
            case NONE -> true;
            case PAGE_STATUS, NOT_A_DOCUMENT -> page;
            case MISSING_ITEMS -> page && shape.format() == Format.JSON && shape.split() == Split.QUERY && shape.bare() < 0;
            case DOCUMENT_STATUS -> position && depth > 0 && refused(shape, fault.count());
            case NESTED_STATUS -> position && fault.count() >= 2 && fault.count() <= depth;
            case ACCEPTED_STATUS -> position && depth > 0 && shape.requests().accept() != Accept.NONE;
            case RETRIED_TO_SUCCESS, RETRIED_TO_FAILURE -> fault.count() >= 1 && retried(shape, page, position);
            case ITEM_WITHOUT_KEY, STORE_REFUSES -> position;
            case PAGE_OF_FAILURES -> fault.at() >= 0 && fault.at() < shape.reachedPages() && depth > 0
                    && shape.pages().get(fault.at()) > 0;
            case STOP -> fault.at() >= 1;
            case ENTRY_LIMIT -> position && (fault.count() == 0 || fault.count() == 1);
        };
    }

    // a status the document's accept lines do not take: 500, or 404 unless accept takes it by its code alone
    private static boolean refused(CaseShape shape, int status) {
        return status == 500 || status == 404 && shape.requests().accept() != Accept.CODES;
    }

    // the request with retry while: the page, or the document
    private static boolean retried(CaseShape shape, boolean page, boolean position) {
        Retry retry = shape.requests().retry();
        return retry == Retry.PAGE ? page : retry == Retry.DOCUMENT && position;
    }

    // whether the source is asked for a page by its index in a run from the start: by position, only a page that
    // holds entries is
    private static boolean pageAnswered(CaseShape shape, int page) {
        return !shape.paginates() || !shape.paging().byPosition() || shape.pages().get(page) > 0;
    }
}
