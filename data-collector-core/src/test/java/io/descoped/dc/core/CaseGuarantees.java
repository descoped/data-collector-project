package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.core.CaseFault.Kind;
import io.descoped.dc.core.CaseRun.StreamMessage;
import io.descoped.dc.core.CaseRunner.CaseOutcome;
import io.descoped.dc.core.CrawlOracle.Simulation;
import io.descoped.dc.core.CrawlRunner.Commit;
import io.descoped.dc.core.CrawlRunner.CrawlOutcome;
import io.descoped.dc.core.CrawlRunner.CrawlRun;
import io.descoped.dc.core.crawl.CrawlMark;
import io.descoped.dc.core.engine.RecordPosition;
import io.descoped.dc.testkit.StreamGuarantees;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * What dc guarantees of the stream of a made-up case, on any engine, however its first run ends. The test kit's
 * {@link StreamGuarantees} holds what three runs of any specification keep; here is what the shape of a made-up case
 * says besides:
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
 * <p>
 * Of a made-up crawl, the stream and the page topic are those of the reference ({@link CrawlOracle}), which computes
 * F, the stream and the commit records from the site and the text by the rules of {@code crawl 1}, whatever the places:
 * <ul>
 * <li>a run without a fault ends as the reference does, and its stream and page topic are the reference's, message
 * for message;</li>
 * <li>a run that an entry limit or a failing run ends writes what the reference writes before the entry it ends at; a
 * run that a stop or a block ends writes a prefix of the reference's stream and page topic, nothing at or after the
 * entry a block hit;</li>
 * <li>each commit record is at its mark, once, in order, and only when every entry of its batch is in the stream, and
 * the stream is never more than one batch past the last record;</li>
 * <li>the resume completes the stream and the page topic as the reference does: the entries the first run wrote stay
 * as they are, and the rest is the crawl of the site without the fault.</li>
 * </ul>
 */
final class CaseGuarantees {

    private static final ObjectMapper JSON = new ObjectMapper();

    private CaseGuarantees() {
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
        CaseRun resume = outcome.resume();
        broken.addAll(StreamGuarantees.broken(stored(plain, fault), stored(first, fault), stored(resume, fault),
                StreamMessage::position));
        if (fault.kind() == Kind.STORE_REFUSES) {
            check(broken, first.positions().stream().allMatch(position -> Integer.parseInt(position) < fault.at()),
                    "nothing at or after a refused publish: " + first.positions());
        }
        pages(broken, "the run with the fault", shape, first);
        check(broken, CaseRun.COMPLETED.equals(resume.end()), "the resume completes: " + resume.end() + " " + resume.causes());
        pages(broken, "the resume", shape, resume);
        return broken;
    }

    // the stream of a run as it is compared: each message as stored (StreamMessage.stored); of the document a taken
    // status hit, which differs, the position alone
    private static List<StreamMessage> stored(CaseRun run, CaseFault fault) {
        return run.stream().stream().map(StreamMessage::stored)
                .map(message -> fault.kind() == Kind.ACCEPTED_STATUS
                        && message.position().equals(String.valueOf(fault.at()))
                        ? new StreamMessage(message.position(), List.of()) : message)
                .toList();
    }

    // each kept page once, in order, as a record of the feed, and every entry of it in the stream; one get keeps
    // no page
    private static void pages(List<String> broken, String run, CaseShape shape, CaseRun result) {
        List<StreamMessage> kept = result.pages().stream()
                .filter(page -> kind(page.position()).equals(RecordPosition.PAGE)).toList();
        if (!shape.feeds()) {
            check(broken, kept.isEmpty(), run + " keeps no pages: " + result.pagePositions());
            return;
        }
        List<JsonNode> marks = kept.stream().map(CaseGuarantees::mark).toList();
        check(broken, marks.stream().allMatch(mark -> mark != null && "page".equals(mark.path("function").asText())),
                run + " keeps each page as a record of the feed: " + result.pagePositions());
        if (marks.contains(null)) {
            return;
        }
        // a page read again whose entries were all written before is kept again, without its body
        List<Integer> pages = kept.stream().filter(CaseGuarantees::hasPage)
                .map(page -> mark(page).path("page").asInt()).toList();
        check(broken, IntStream.range(1, pages.size()).allMatch(i -> pages.get(i) > pages.get(i - 1)),
                run + " keeps each page once, in order: " + pages);
        Set<String> written = new HashSet<>(result.positions());
        for (int page : marks.stream().map(mark -> mark.path("page").asInt()).toList()) {
            List<String> entries = entries(shape, page).stream().map(String::valueOf).toList();
            check(broken, written.containsAll(entries),
                    run + " keeps the page " + page + " only when every entry of it is in the stream: " + entries);
        }
    }

    // the kind of a record of the page topic, or none when its position is not of layout 1
    private static String kind(String position) {
        RecordPosition record = RecordPosition.parse(position);
        return record == null ? "" : record.kind();
    }

    // whether a record of the page topic has the page beside its mark
    private static boolean hasPage(StreamMessage message) {
        return message.contents().stream().anyMatch(content -> content.startsWith("page="));
    }

    // the mark of a record of the page topic, as a run read it, or null
    private static JsonNode mark(StreamMessage message) {
        for (String content : message.contents()) {
            if (content.startsWith("mark=")) {
                try {
                    return JSON.readTree(content.substring("mark=".length()));
                } catch (IOException _) {
                    return null;
                }
            }
        }
        return null;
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

    /**
     * What the runs of a made-up crawl break of the guarantees.
     *
     * @param generated the case
     * @param outcome   what each run gave
     * @return each guarantee broken, as text; empty when every one holds
     */
    static List<String> broken(GeneratedCrawl generated, CrawlOutcome outcome) {
        List<String> broken = new ArrayList<>();
        CrawlFault fault = generated.fault();
        CrawlRun first = outcome.first();
        Simulation expected = fault.any() ? CrawlOracle.first(generated) : CrawlOracle.plain(generated.shape());
        String run = fault.any() ? "the run with the fault" : "the run";
        if (fault.kind() == CrawlFault.Kind.STOP || fault.kind() == CrawlFault.Kind.BLOCK) {
            boolean blocked = expected.stop() == CrawlOracle.Stop.BLOCK;
            int most = blocked ? expected.stoppedAt() : expected.stream().size();
            check(broken, !blocked || CaseRun.FAILED.equals(first.end()),
                    run + " fails at the block: " + first.end() + " " + first.causes());
            check(broken, isPrefix(first.stream(), expected.stream()) && first.stream().size() <= most,
                    run + " writes a prefix of the reference's stream" + (blocked ? ", nothing at or after the"
                            + " entry " + most + " the block hit" : "") + ": "
                            + difference(first.stream(), expected.stream().subList(0, Math.min(most,
                            expected.stream().size()))));
            check(broken, isPrefix(records(first), expected.commits()),
                    run + " keeps a prefix of the reference's commit records: "
                            + difference(records(first), expected.commits()));
        } else {
            String end = expected.fails() ? CaseRun.FAILED : CaseRun.COMPLETED;
            check(broken, end.equals(first.end()), run + " ends as the reference does, " + end + ": " + first.end()
                    + " " + first.causes());
            check(broken, first.stream().equals(expected.stream()), run + " writes the reference's stream: "
                    + difference(first.stream(), expected.stream()));
            check(broken, records(first).equals(expected.commits()), run + " keeps the reference's commit records: "
                    + difference(records(first), expected.commits()));
        }
        commits(broken, run, first);
        if (!fault.any()) {
            return broken;
        }
        CrawlRun resume = outcome.resume();
        List<CrawlOracle.Message> written = expected.stream().subList(0, Math.min(first.stream().size(),
                expected.stream().size()));
        Simulation after = CrawlOracle.resume(generated, written, committedEnd(first));
        String end = after.fails() ? CaseRun.FAILED : CaseRun.COMPLETED;
        check(broken, end.equals(resume.end()), "the resume ends as the reference does, " + end + ": "
                + resume.end() + " " + resume.causes());
        check(broken, resume.stream().equals(after.stream()), "the resume completes the stream as the reference"
                + " does: " + difference(resume.stream(), after.stream()));
        check(broken, records(resume).equals(after.commits()), "the resume completes the page topic as the"
                + " reference does: " + difference(records(resume), after.commits()));
        commits(broken, "the resume", resume);
        return broken;
    }

    // each commit record at its mark, the crawl's, numbered from 1 in order, of one fingerprint; every entry of a
    // committed batch in the stream, and the stream at most one batch past the last commit
    private static void commits(List<String> broken, String run, CrawlRun result) {
        List<CrawlMark> marks = result.commits().stream().map(commit -> CrawlMark.of(commit.mark())).toList();
        List<RecordPosition> positions = result.commits().stream()
                .map(commit -> RecordPosition.parse(commit.position())).toList();
        boolean atMarks = marks.stream().noneMatch(Objects::isNull) && result.commits().stream()
                .noneMatch(commit -> commit.commitRecord() == null)
                && positions.stream().noneMatch(Objects::isNull)
                && IntStream.range(0, positions.size()).allMatch(i -> positions.get(i).n() == i + 1
                && RecordPosition.COMMIT.equals(positions.get(i).kind())
                && positions.get(i).key().equals(positions.getFirst().key()));
        check(broken, atMarks, run + " keeps each commit record at a mark of the crawl: " + result.commits());
        if (!atMarks) {
            return;
        }
        check(broken, IntStream.range(0, marks.size()).allMatch(i -> marks.get(i).commit() == i + 1
                        && marks.get(i).crawl().equals("site")
                        && marks.get(i).fingerprint().equals(marks.getFirst().fingerprint())
                        && result.commits().get(i).commitRecord().path("commit").asLong() == i + 1),
                run + " keeps each commit once, in order, at its mark: " + marks);
        int committed = committedEnd(result);
        check(broken, marks.isEmpty() ? result.stream().isEmpty()
                        : result.stream().size() >= committed && result.stream().size() <= committed + CrawlOracle.BATCH,
                run + " has every entry of a committed batch in the stream, and at most one batch more: "
                        + result.stream().size() + " messages, the last commit at " + committed);
    }

    // where the last batch the page topic committed ends: 0 when it committed none
    private static int committedEnd(CrawlRun run) {
        for (int i = run.commits().size() - 1; i >= 0; i--) {
            JsonNode commitRecord = run.commits().get(i).commitRecord();
            if (commitRecord != null && commitRecord.has("batch")) {
                return commitRecord.get("batch").get(1).asInt();
            }
        }
        return 0;
    }

    private static List<JsonNode> records(CrawlRun run) {
        return run.commits().stream().map(Commit::commitRecord).toList();
    }

    private static boolean isPrefix(List<?> list, List<?> of) {
        return list.size() <= of.size() && list.equals(of.subList(0, list.size()));
    }

    // where two lists first differ: the index, and the item of each
    private static String difference(List<?> was, List<?> expected) {
        for (int i = 0; i < Math.min(was.size(), expected.size()); i++) {
            if (!was.get(i).equals(expected.get(i))) {
                return "at " + i + "\n      expected " + detail(expected.get(i)) + "\n      was      "
                        + detail(was.get(i));
            }
        }
        if (was.size() == expected.size()) {
            return "the same";
        }
        return was.size() + " items, the reference " + expected.size() + (was.size() < expected.size()
                ? ", the first missing " + detail(expected.get(was.size()))
                : ", the first more " + detail(was.get(expected.size())));
    }

    private static String detail(Object item) {
        return item instanceof CrawlOracle.Message message ? message.position() + " " + message.crawlRecord()
                + (message.document() == null ? "" : " +document of " + message.document().length + " bytes")
                : String.valueOf(item);
    }

    /**
     * The guarantees as the failure message of a made-up crawl.
     *
     * @param generated the case
     * @param broken    the guarantees broken
     * @param outcome   what each run gave
     * @return the message
     */
    static String message(GeneratedCrawl generated, List<String> broken, CrawlOutcome outcome) {
        return generated + " breaks the guarantees of the stream:\n  " + String.join("\n  ", broken)
                + "\n" + generated.describe() + "\n" + outcome;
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
