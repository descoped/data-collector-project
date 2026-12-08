package io.descoped.dc.testkit;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * What dc guarantees of the stream of a topic, however a run ends, checked on what three runs of one specification
 * wrote: a run that nothing disturbed, a run that ended early, and the run that resumed it.
 * <ul>
 * <li>the stream holds one message per position;</li>
 * <li>the stream of the run that ended early is a prefix of the undisturbed stream: the same messages, in the same
 * order, from the start;</li>
 * <li>the resume completes the stream: after it, the stream is the undisturbed stream, each position once.</li>
 * </ul>
 * {@link SpecificationCase#assertResumes} runs a specification so and checks it.
 */
public final class StreamGuarantees {

    private StreamGuarantees() {
    }

    /**
     * What the streams of three runs break of the guarantees. The manifest of a message, which holds the time of its
     * request and the like, is not compared.
     *
     * @param reference   the stream of a run nothing disturbed
     * @param interrupted the stream after a run of the same specification and source that ended early
     * @param resumed     the stream after the run that resumed it, on the same store
     * @return each guarantee broken, as text; empty when every one holds
     */
    public static List<String> broken(List<Message> reference, List<Message> interrupted, List<Message> resumed) {
        return broken(reference.stream().map(Message::stored).toList(),
                interrupted.stream().map(Message::stored).toList(),
                resumed.stream().map(Message::stored).toList(), Message::position);
    }

    /**
     * What the streams of three runs break of the guarantees, for a test that reads its messages in a form of its own,
     * such as one that leaves out what differs between two runs of its source.
     *
     * @param <M>         a message, equal to another when both hold what the test compares
     * @param reference   the stream of a run nothing disturbed
     * @param interrupted the stream after a run that ended early
     * @param resumed     the stream after the run that resumed it
     * @param position    the position of a message
     * @return each guarantee broken, as text; empty when every one holds
     */
    public static <M> List<String> broken(List<M> reference, List<M> interrupted, List<M> resumed,
                                          Function<? super M, String> position) {
        List<String> broken = new ArrayList<>();
        Set<String> positions = new HashSet<>();
        if (!reference.stream().map(position).allMatch(positions::add)) {
            broken.add("the run without a fault writes each position once: " + positions(reference, position));
        }
        if (interrupted.size() > reference.size() || !interrupted.equals(reference.subList(0, interrupted.size()))) {
            broken.add("the stream of the run that ended early is a prefix of the stream without it: "
                    + positions(interrupted, position));
        }
        if (!resumed.equals(reference)) {
            broken.add("the resume completes the stream: " + positions(resumed, position));
        }
        return broken;
    }

    private static <M> List<String> positions(List<M> stream, Function<? super M, String> position) {
        return stream.stream().<String>map(position).toList();
    }
}
