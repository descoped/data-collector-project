package io.descoped.dc.core;

import io.descoped.dc.core.ListingGenerator.ListingCase;
import io.descoped.dc.core.ListingGenerator.Shape;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.testkit.content.RefusingContentStore;
import io.descoped.dc.testkit.Ending;

import java.util.ArrayList;
import java.util.List;

/**
 * The reference of a made-up case of more than one listing ({@link ListingGenerator}): the stream each of its runs
 * must leave, worked out from the case alone, on one thread, by the rules of resume, and the runs on the engine that it
 * holds to them, message for message.
 * <ul>
 * <li>Every run writes the listings in the order the text calls them, each listing's entries in the source's
 * order.</li>
 * <li>The run with the fault writes the stream up to the position its store refuses, and fails there; without a
 * fault it writes the whole stream. A case with a second fault runs once more with it, later in the same listing, and
 * that run writes the stream up to it.</li>
 * <li>The run after it completes the stream: after it, the topic holds every entry once, in order, as one run without
 * a fault writes it (but a job created again after a run without a fault, which is a new pass). That holds across
 * every hand-over: a list or a feed that ended is not written again, the listing the run stopped in goes on, and a
 * job created again with a new id replaces the one not ended.</li>
 * <li>Once the source has grown, the run after writes only what it gained, listing by listing: each list's new entry,
 * each feed's new entry on its last page, wherever the source puts it, after the last entry, before the first, or in
 * place of the last, which is gone; for a feed that carries a delta, the entry the delta gives. A job created again
 * after one that ended is a new pass, which writes every entry of the job again: a position a source gives again in a
 * new pass is written again, by the rule.</li>
 * </ul>
 */
final class ListingOracle {

    private ListingOracle() {
    }

    /**
     * The stream of every entry of a case, in the order one run without a fault writes it.
     *
     * @param listingCase the case
     * @param grown       whether the source has grown
     * @return the positions
     */
    static List<String> whole(ListingCase listingCase, boolean grown) {
        List<String> positions = new ArrayList<>();
        for (int listing = 0; listing < listingCase.pages().size(); listing++) {
            positions.addAll(listingCase.positions(listing, grown));
        }
        return positions;
    }

    /**
     * The stream the first run leaves: up to the position its store refuses.
     *
     * @param listingCase the case
     * @return the positions
     */
    static List<String> first(ListingCase listingCase) {
        List<String> whole = whole(listingCase, false);
        return listingCase.fault() < 0 ? whole : whole.subList(0, listingCase.fault());
    }

    /**
     * The stream after the second run: the whole stream, each entry once; or, for a job created again after a first
     * run without a fault, which ended its pass, the whole job twice.
     *
     * @param listingCase the case
     * @return the positions
     */
    static List<String> second(ListingCase listingCase) {
        List<String> positions = new ArrayList<>(whole(listingCase, false));
        if (listingCase.shape() == Shape.NEW_ID && listingCase.fault() < 0) {
            positions.addAll(whole(listingCase, false));
        }
        return positions;
    }

    /**
     * The stream after the run once the source has grown: the stream after the second run, then what each listing
     * gained, or, for a job created again, the whole job again.
     *
     * @param listingCase the case
     * @return the positions
     */
    static List<String> grown(ListingCase listingCase) {
        List<String> positions = new ArrayList<>(second(listingCase));
        if (listingCase.shape() == Shape.NEW_ID) {
            positions.addAll(whole(listingCase, true));
            return positions;
        }
        for (int listing = 0; listing < listingCase.pages().size(); listing++) {
            positions.add(listingCase.gained(listing));
        }
        return positions;
    }

    /**
     * Runs a case on the engine, its three runs on one topic, and gives what they break of the reference.
     *
     * @param listingCase the case
     * @return each difference, as text; empty when the runs are the reference's
     * @throws InterruptedException when the test is interrupted
     */
    static List<String> broken(ListingCase listingCase) throws InterruptedException {
        List<String> broken = new ArrayList<>();
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.configure("data.collector.task.read-ahead", String.valueOf(listingCase.readAhead()));
            ListingGenerator.Source source = new ListingGenerator.Source(listingCase);
            engineCase.source().script(source::answer);
            String text = listingCase.text();
            String topic = ListingGenerator.TOPIC;

            List<String> whole = whole(listingCase, false);
            Ending first = listingCase.fault() < 0 ? engineCase.run(text)
                    : engineCase.run(text, RefusingContentStore.refusingFrom(engineCase.store(), topic,
                    whole.get(listingCase.fault())));
            RunStatus firstEnd = listingCase.fault() < 0 ? RunStatus.COMPLETED : RunStatus.FAILED;
            check(broken, firstEnd == first.status(), "the run with the fault ends " + firstEnd + ": "
                    + first.status() + " " + first.causes());
            check(broken, first(listingCase).equals(engineCase.positions(topic)), "the run with the fault writes "
                    + first(listingCase) + ": " + engineCase.positions(topic));

            if (listingCase.again() >= 0) {
                Ending again = engineCase.run(text, RefusingContentStore.refusingFrom(engineCase.store(), topic,
                        whole.get(listingCase.again())));
                check(broken, again.status() == RunStatus.FAILED, "the run with the second fault fails: "
                        + again.status() + " " + again.causes());
                List<String> twice = whole.subList(0, listingCase.again());
                check(broken, twice.equals(engineCase.positions(topic)), "the run with the second fault writes "
                        + twice + ": " + engineCase.positions(topic));
            }

            Ending resumed = engineCase.run(text);
            check(broken, resumed.status() == RunStatus.COMPLETED, "the resume completes: " + resumed.status()
                    + " " + resumed.causes());
            check(broken, second(listingCase).equals(engineCase.positions(topic)), "the resume completes the stream,"
                    + " each entry once, " + second(listingCase) + ": " + engineCase.positions(topic));

            source.grow();
            Ending again = engineCase.run(text);
            check(broken, again.status() == RunStatus.COMPLETED, "the run after the source grew completes: "
                    + again.status() + " " + again.causes());
            check(broken, grown(listingCase).equals(engineCase.positions(topic)), "the run after the source grew"
                    + " writes what it gained, " + grown(listingCase) + ": " + engineCase.positions(topic));
            if (listingCase.shape() == Shape.CARRIED) {
                List<String> lines = engineCase.source().lines();
                check(broken, "GET /l0?page=d0".equals(lines.getLast()), "the pass after the source grew asks the"
                        + " delta its pass before carried, and nothing else of the feed: " + lines);
            }
        }
        return broken;
    }

    private static void check(List<String> broken, boolean holds, String what) {
        if (!holds) {
            broken.add(what);
        }
    }
}
