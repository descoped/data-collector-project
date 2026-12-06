package io.descoped.dc.core;

import io.descoped.dc.core.CaseFault.Kind;
import io.descoped.dc.core.CaseShape.Accept;
import io.descoped.dc.core.CaseShape.Body;
import io.descoped.dc.core.CaseShape.Format;
import io.descoped.dc.core.CaseShape.Item;
import io.descoped.dc.core.CaseShape.Key;
import io.descoped.dc.core.CaseShape.Method;
import io.descoped.dc.core.CaseShape.Paging;
import io.descoped.dc.core.CaseShape.Requests;
import io.descoped.dc.core.CaseShape.Retry;
import io.descoped.dc.core.CaseShape.Split;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Makes a case that fails smaller: fewer pages, fewer entries, a step dropped, a setting made plain, the fault
 * dropped, one change at a time, as long as the case still fails. The case it gives is the smallest it found that
 * still fails; a case that fails only now and then may shrink less.
 */
final class CaseShrinker {

    // how many smaller cases are tried at most, and for how long
    private static final int MOST_TRIES = 300;
    private static final Duration MOST_TIME = Duration.ofMinutes(3);

    private CaseShrinker() {
    }

    /**
     * The smallest case found that still fails.
     *
     * @param failing the case that fails
     * @param fails   whether a case fails
     * @return the smallest case that failed
     */
    static GeneratedCase shrink(GeneratedCase failing, Predicate<GeneratedCase> fails) {
        long deadline = System.nanoTime() + MOST_TIME.toNanos();
        GeneratedCase smallest = failing;
        int tries = 0;
        boolean smaller = true;
        while (smaller && tries < MOST_TRIES && System.nanoTime() < deadline) {
            smaller = false;
            for (GeneratedCase candidate : smaller(smallest)) {
                tries++;
                if (fails.test(candidate)) {
                    smallest = candidate;
                    smaller = true;
                    break;
                }
                if (tries >= MOST_TRIES || System.nanoTime() >= deadline) {
                    break;
                }
            }
        }
        return smallest;
    }

    /**
     * The cases one change smaller than a case, that the generator allows.
     *
     * @param generated the case
     * @return the smaller cases, the largest change first
     */
    static List<GeneratedCase> smaller(GeneratedCase generated) {
        CaseShape shape = generated.shape();
        CaseFault fault = generated.fault();
        List<GeneratedCase> smaller = new ArrayList<>();
        if (fault.any()) {
            smaller.add(generated.with(shape, CaseFault.NONE));
        }
        pages(shape).forEach(fewer -> smaller.add(generated.with(fewer, fault)));
        steps(shape).forEach(plainer -> smaller.add(generated.with(plainer, fault)));
        settings(shape).forEach(plainer -> smaller.add(generated.with(plainer, fault)));
        faults(fault).forEach(plainer -> smaller.add(generated.with(shape, plainer)));
        return smaller.stream().filter(candidate -> CaseFaults.valid(candidate.shape(), candidate.fault())).toList();
    }

    // a page fewer, at the end or the start, and an entry fewer on a page
    private static List<CaseShape> pages(CaseShape shape) {
        List<CaseShape> fewer = new ArrayList<>();
        List<Integer> pages = shape.pages();
        if (pages.size() > 1) {
            fewer.add(CaseFaults.withPages(shape, pages.subList(0, pages.size() - 1),
                    shape.bare() == pages.size() - 1 ? -1 : shape.bare()));
            fewer.add(CaseFaults.withPages(shape, pages.subList(1, pages.size()), Math.max(-1, shape.bare() - 1)));
        }
        for (int page = 0; page < pages.size(); page++) {
            if (pages.get(page) > 0) {
                List<Integer> less = new ArrayList<>(pages);
                less.set(page, pages.get(page) - 1);
                fewer.add(CaseFaults.withPages(shape, less, shape.bare()));
            }
        }
        return fewer;
    }

    // a step of an item dropped, or a fetch less deep
    private static List<CaseShape> steps(CaseShape shape) {
        Item item = shape.item();
        List<Item> plainer = new ArrayList<>();
        if (item.depth() > 0) {
            int depth = item.depth() - 1;
            plainer.add(depth == 0
                    ? new Item(true, item.state(), item.variable(), item.each(), 0, Method.GET, Body.NONE, false)
                    : new Item(item.store(), item.state(), item.variable(), item.each(), depth, item.method(), item.body(), item.documentEach()));
        }
        plainer.add(new Item(item.store(), item.state(), item.variable(), false, item.depth(), item.method(), item.body(), item.documentEach()));
        plainer.add(new Item(item.store(), item.state(), item.variable(), item.each(), item.depth(), item.method(), item.body(), false));
        plainer.add(new Item(item.store(), false, item.variable(), item.each(), item.depth(), item.method(), item.body(), item.documentEach()));
        plainer.add(new Item(item.store(), item.state(), false, item.each(), item.depth(), item.method(), item.body(), item.documentEach()));
        plainer.add(new Item(false, false, item.variable(), item.each(), item.depth(), item.method(), item.body(), item.documentEach()));
        plainer.add(new Item(item.store(), item.state(), item.variable(), item.each(), item.depth(), Method.GET, Body.NONE, item.documentEach()));
        plainer.add(new Item(item.store(), item.state(), item.variable(), item.each(), item.depth(), item.method(), Body.NONE, item.documentEach()));
        return plainer.stream().filter(other -> !other.equals(item)).map(other -> CaseFaults.withItem(shape, other)).toList();
    }

    // a setting made plain: the headers, the variable, the rules, the limits, the threads, the paging, the format
    private static List<CaseShape> settings(CaseShape shape) {
        List<CaseShape> plainer = new ArrayList<>();
        Requests requests = shape.requests();
        plainer.add(CaseFaults.withRequests(shape, new Requests(false, false, false, requests.retry(), requests.accept(),
                requests.atOnce(), requests.perSecond(), requests.busy(), requests.slow())));
        plainer.add(CaseFaults.withRequests(shape, new Requests(requests.specificationHeader(), requests.functionHeader(),
                requests.baseVariable(), requests.retry(), requests.accept(), 0, 0, requests.busy(), requests.slow())));
        plainer.add(CaseFaults.withRequests(shape, new Requests(requests.specificationHeader(), requests.functionHeader(),
                requests.baseVariable(), requests.retry(), requests.accept(), requests.atOnce(), requests.perSecond(),
                0, 0)));
        plainer.add(CaseFaults.withRequests(shape, requests.withRules(Retry.NONE, requests.accept())));
        plainer.add(CaseFaults.withRequests(shape, requests.withRules(requests.retry(), Accept.NONE)));
        plainer.add(new CaseShape(shape.format(), shape.split(), shape.key(), shape.paging(), shape.pages(),
                shape.bare(), shape.item(), shape.requests(), false, shape.threads()));
        plainer.add(new CaseShape(shape.format(), shape.split(), shape.key(), shape.paging(), shape.pages(),
                shape.bare(), shape.item(), shape.requests(), shape.limit(), 1));
        plainer.add(new CaseShape(shape.format(), shape.split(), Key.QUERY, shape.paging(), shape.pages(),
                shape.bare(), shape.item(), shape.requests(), shape.limit(), shape.threads()));
        if (shape.format() == Format.XML || shape.split() == Split.STREAM) {
            plainer.add(new CaseShape(Format.JSON, Split.QUERY, shape.key(), shape.paging(), shape.pages(),
                    shape.bare(), shape.item(), shape.requests(), shape.limit(), shape.threads()));
        }
        Paging paging = shape.paging();
        if (paging != null) {
            plainer.add(new CaseShape(shape.format(), shape.split(), shape.key(), new Paging(1, paging.byPosition(), false),
                    shape.pages(), shape.bare(), shape.item(), shape.requests(), shape.limit(), shape.threads()));
        }
        return plainer.stream().filter(other -> !other.equals(shape)).toList();
    }

    // a fault that hits earlier, or retries fewer times
    private static List<CaseFault> faults(CaseFault fault) {
        List<CaseFault> plainer = new ArrayList<>();
        if (fault.kind() == Kind.RETRIED_TO_SUCCESS || fault.kind() == Kind.RETRIED_TO_FAILURE) {
            plainer.add(new CaseFault(fault.kind(), fault.at(), fault.count() - 1));
        }
        if (fault.kind() == Kind.STOP || fault.kind() == Kind.ENTRY_LIMIT || fault.kind() == Kind.STOP_AT_PUBLISH) {
            plainer.add(new CaseFault(fault.kind(), fault.at() - 1, fault.count()));
        }
        return plainer;
    }
}
