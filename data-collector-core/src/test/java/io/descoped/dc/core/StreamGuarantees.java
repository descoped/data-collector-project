package io.descoped.dc.core;

import io.descoped.dc.core.CaseFault.Kind;
import io.descoped.dc.core.CaseRun.StreamMessage;
import io.descoped.dc.core.CaseRunner.CaseOutcome;
import io.descoped.dc.core.executor.PageMark;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * What dc guarantees of the stream of a made-up case, on any engine, however its first run ends:
 * <ul>
 * <li>a run without a fault completes, and its stream holds every entry of the feed once, in the source's order;</li>
 * <li>the stream of a run with a fault is a prefix of the stream without it: one message per position, in the
 * source's order, no position twice, each message as the run without the fault writes it; nothing at or after the
 * position of a refused publish;</li>
 * <li>a page is in {@code <topic>-pages} once, in order, and only when every entry of it is in the stream;</li>
 * <li>the resume completes the stream: after it, the stream is the stream of the run without the fault.</li>
 * </ul>
 * A fault that the specification takes (an {@code accept} of the status) ends as the run without it does, but for
 * the content of the document it hit.
 */
final class StreamGuarantees {

    private StreamGuarantees() {
    }

    /**
     * What a case's runs on one engine break of the guarantees.
     *
     * @param generated the case
     * @param outcome   what each run gave
     * @return each guarantee broken, as text; empty when every one holds
     */
    static List<String> broken(GeneratedCase generated, CaseOutcome outcome) {
        List<String> broken = new ArrayList<>();
        CaseShape shape = generated.shape();
        CaseRun plain = outcome.plain();
        List<String> expected = IntStream.rangeClosed(1, shape.reachedEntries()).mapToObj(String::valueOf).toList();
        check(broken, CaseRun.COMPLETED.equals(plain.end()), "the run without a fault completes: " + plain.end() + " " + plain.causes());
        check(broken, expected.equals(plain.positions()), "the run without a fault writes every entry once, in order: " + plain.positions());
        pages(broken, "the run without a fault", shape, plain);
        if (!generated.fault().any()) {
            return broken;
        }
        CaseFault fault = generated.fault();
        CaseRun first = outcome.first();
        check(broken, isPrefix(first.stream(), plain.stream(), fault),
                "the stream of the run with the fault is a prefix of the stream without it: " + first.positions());
        if (fault.kind() == Kind.STORE_REFUSES) {
            check(broken, first.positions().stream().allMatch(position -> Integer.parseInt(position) < fault.at()),
                    "nothing at or after a refused publish: " + first.positions());
        }
        pages(broken, "the run with the fault", shape, first);
        CaseRun resume = outcome.resume();
        check(broken, CaseRun.COMPLETED.equals(resume.end()), "the resume completes: " + resume.end() + " " + resume.causes());
        check(broken, resume.stream().size() == plain.stream().size() && isPrefix(resume.stream(), plain.stream(), fault),
                "the resume completes the stream: " + resume.positions());
        pages(broken, "the resume", shape, resume);
        return broken;
    }

    // whether a stream is a prefix of the stream without the fault, as stored (StreamMessage.stored); the document a
    // taken status hit differs
    private static boolean isPrefix(List<StreamMessage> stream, List<StreamMessage> plain, CaseFault fault) {
        if (stream.size() > plain.size()) {
            return false;
        }
        for (int i = 0; i < stream.size(); i++) {
            StreamMessage message = stream.get(i).stored();
            StreamMessage expected = plain.get(i).stored();
            boolean taken = fault.kind() == Kind.ACCEPTED_STATUS && message.position().equals(String.valueOf(fault.at()));
            if (taken ? !message.position().equals(expected.position()) : !message.equals(expected)) {
                return false;
            }
        }
        return true;
    }

    // each kept page once, in order, under the mark of the feed, and every entry of it in the stream; one get keeps
    // no page
    private static void pages(List<String> broken, String run, CaseShape shape, CaseRun result) {
        if (!shape.feeds()) {
            check(broken, result.pages().isEmpty(), run + " keeps no pages: " + result.pagePositions());
            return;
        }
        List<PageMark> marks = result.pagePositions().stream().map(PageMark::parse).toList();
        check(broken, marks.stream().allMatch(mark -> mark != null && "page".equals(mark.feed())),
                run + " keeps each page under the mark of the feed: " + result.pagePositions());
        if (marks.contains(null)) {
            return;
        }
        List<Integer> pages = marks.stream().map(mark -> Integer.valueOf(String.valueOf(mark.page()))).toList();
        check(broken, IntStream.range(1, pages.size()).allMatch(i -> pages.get(i) > pages.get(i - 1)),
                run + " keeps each page once, in order: " + pages);
        Set<String> written = new HashSet<>(result.positions());
        for (int page : pages) {
            List<String> entries = entries(shape, page).stream().map(String::valueOf).toList();
            check(broken, written.containsAll(entries),
                    run + " keeps the page " + page + " only when every entry of it is in the stream: " + entries);
        }
    }

    /**
     * The positions the source gives on a page, as the page's paging value names it: the number of the page, or the
     * position the page starts from.
     *
     * @param shape the shape
     * @param page  the page's paging value
     * @return the positions
     */
    static List<Integer> entries(CaseShape shape, int page) {
        if (shape.paging().byPosition()) {
            int index = shape.pageOf(page);
            return index < 0 ? List.of() : IntStream.range(page, shape.first(index) + shape.pages().get(index)).boxed().toList();
        }
        if (page >= shape.pages().size() || page == shape.bare()) {
            return List.of();
        }
        return IntStream.range(shape.first(page), shape.first(page) + shape.pages().get(page)).boxed().toList();
    }

    private static void check(List<String> broken, boolean holds, String guarantee) {
        if (!holds) {
            broken.add(guarantee);
        }
    }

    /**
     * The guarantees as the failure message of a case.
     *
     * @param generated the case
     * @param broken    the guarantees broken
     * @param outcome   what each run gave
     * @return the message
     */
    static String message(GeneratedCase generated, List<String> broken, CaseOutcome outcome) {
        return generated + " breaks the guarantees of the stream:\n  " + String.join("\n  ", broken)
                + "\n" + generated.describe() + "\n" + outcome;
    }
}
