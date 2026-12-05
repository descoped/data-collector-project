package io.descoped.dc.core;

import io.descoped.dc.core.CaseFault.Kind;
import io.descoped.dc.core.CaseShape.Accept;
import io.descoped.dc.core.CaseShape.Body;
import io.descoped.dc.core.CaseShape.Format;
import io.descoped.dc.core.CaseShape.Item;
import io.descoped.dc.core.CaseShape.Retry;
import io.descoped.dc.core.CaseShape.Split;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A made-up case: a shape and its fault, made from a seed and the case's number. Its first run meets the fault; a
 * case with a fault is then resumed, and run once more without the fault on a store of its own, the stream it must
 * end with.
 *
 * @param seed   the seed of the run of cases
 * @param number the number of the case in it
 * @param shape  the shape
 * @param fault  the fault, or {@link CaseFault#NONE}
 */
record GeneratedCase(long seed, int number, CaseShape shape, CaseFault fault) {

    /**
     * The text of the specification of the first run: with the entry limit of the fault when it is the
     * specification's.
     *
     * @return the text
     */
    String text() {
        boolean limited = fault.kind() == Kind.ENTRY_LIMIT && fault.count() == 0;
        return CaseText.of(shape, title(), limited ? fault.at() : shape.specificationLimit());
    }

    /**
     * The text of the specification of a run without the fault: the resume, and the run the resume must equal.
     *
     * @return the text
     */
    String plainText() {
        return CaseText.of(shape, title(), shape.specificationLimit());
    }

    /**
     * The worker's entry limit of the first run: the fault's when it is the worker's.
     *
     * @return the limit, or 0 for none
     */
    int workerLimit() {
        return fault.kind() == Kind.ENTRY_LIMIT && fault.count() == 1 ? fault.at() : shape.workerLimit();
    }

    private String title() {
        return "case " + number + " of seed " + seed;
    }

    /**
     * The same case with another shape and fault, as the shrinking makes it.
     *
     * @param shape the shape
     * @param fault the fault
     * @return the case
     */
    GeneratedCase with(CaseShape shape, CaseFault fault) {
        return new GeneratedCase(seed, number, shape, fault);
    }

    /**
     * The shapes of part 1 and the faults of part 2 of the comparison that the case has, by name, for the count of
     * what a run of cases covered.
     *
     * @return the names
     */
    List<String> features() {
        List<String> features = new ArrayList<>();
        list(features);
        items(features);
        requests(features);
        features.add(shape.threads() == 0 ? "threads default" : "threads " + shape.threads());
        if (fault.any()) {
            features.add("fault " + fault.kind().name().toLowerCase(Locale.ROOT));
        }
        if (fault.kind() == Kind.PAGE_OF_FAILURES && shape.pages().get(fault.at()) > 1) {
            features.add("several items fail at once on " + (shape.threads() == 1 ? "one thread" : "more threads"));
        }
        return features;
    }

    private void list(List<String> features) {
        boolean json = shape.format() == Format.JSON;
        List<Integer> pages = shape.pages();
        if (shape.paginates()) {
            features.add("paginate");
            features.add("read-ahead " + shape.paging().readAhead());
            features.add(shape.paging().keepPages() ? "pages kept" : "pages not kept");
            features.add(shape.paging().byPosition() ? "cursor by position" : "cursor by page");
            features.add(shape.paging().untilExpression() ? "until expression" : "until is null");
            features.add(pages.size() + " pages");
            if (pages.contains(0)) {
                features.add("an empty page");
            }
            if (pages.size() > 1 && pages.getLast() < pages.stream().mapToInt(Integer::intValue).max().orElse(0)) {
                features.add("a short last page");
            }
        } else {
            features.add(shape.mark() ? "one get from the last position" : "one get");
        }
        if (shape.bare() >= 0) {
            features.add("a page without its items field");
        }
        if (shape.split() == Split.STREAM) {
            features.add(json ? "json-items" : "xml-items");
        } else {
            features.add(json ? "split jq" : "split xpath");
        }
        features.add("key " + shape.key().name().toLowerCase(Locale.ROOT) + (json ? " json" : " xml"));
        features.add(shape.entries() > 8 ? "more than 8 entries" : "8 entries or fewer");
    }

    private void items(List<String> features) {
        Item item = shape.item();
        if (item.store()) {
            features.add(item.state() ? "store with state" : "store");
        }
        if (item.variable()) {
            features.add("item variable");
        }
        if (item.each()) {
            features.add("each in the item");
        }
        if (item.documentEach()) {
            features.add("each in the document");
        }
        features.add("depth " + item.depth());
        if (item.depth() > 0) {
            features.add("document " + item.method().name().toLowerCase(Locale.ROOT));
            if (item.body() != Body.NONE) {
                features.add("body " + item.body().name().toLowerCase(Locale.ROOT));
            }
            if (item.variable()) {
                features.add("call argument of a variable");
            }
        }
    }

    private void requests(List<String> features) {
        if (shape.requests().specificationHeader()) {
            features.add("specification header");
        }
        if (shape.requests().functionHeader()) {
            features.add("function header");
        }
        if (shape.requests().baseVariable()) {
            features.add("specification variable");
        }
        if (shape.requests().retry() != Retry.NONE) {
            features.add("retry while on the " + shape.requests().retry().name().toLowerCase(Locale.ROOT));
        }
        if (shape.requests().accept() != Accept.NONE) {
            features.add("accept " + shape.requests().accept().name().toLowerCase(Locale.ROOT));
        }
        if (shape.limits().specification() || fault.kind() == Kind.ENTRY_LIMIT && fault.count() == 0) {
            features.add("specification limit");
        }
        if (shape.limits().worker() || fault.kind() == Kind.ENTRY_LIMIT && fault.count() == 1) {
            features.add("worker limit");
        }
    }

    /**
     * The case as the message of a case that fails shows it: how to run it again alone, the text of its
     * specification, the script of its source, its fault and the worker's settings.
     *
     * @return the text
     */
    String describe() {
        return "run it again alone with -Dcomparison.seed=" + seed + " -Dcomparison.case=" + number
                + "\nthe specification of the first run:\n" + text()
                + "the source: " + new CaseSource(shape, fault, () -> {
                }).describe()
                + "\nthe worker: threads " + (shape.threads() == 0 ? "default" : shape.threads())
                + ", entry limit " + (workerLimit() == 0 ? "none" : workerLimit())
                + "\nthe shape: " + shape;
    }

    @Override
    public String toString() {
        return "case " + number + " of seed " + seed + " (" + fault + ")";
    }
}
