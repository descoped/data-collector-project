package io.descoped.dc.testkit;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Each guarantee is found broken, and streams that keep them break none.
 */
class StreamGuaranteesTest {

    static Message message(String position, String entry, String manifest) {
        return new Message(position, Map.of("entry", entry.getBytes(StandardCharsets.UTF_8),
                "manifest.json", manifest.getBytes(StandardCharsets.UTF_8)));
    }

    static List<Message> stream(String run, String... positions) {
        return Stream.of(positions).map(position -> message(position, "entry " + position, run)).toList();
    }

    @Test
    void thatStreamsThatKeepTheGuaranteesBreakNone() {
        assertEquals(List.of(), StreamGuarantees.broken(stream("first", "a", "b", "c"), stream("second", "a"),
                stream("third", "a", "b", "c")));
    }

    @Test
    void thatAPositionWrittenTwiceIsFound() {
        assertEquals(List.of("the run without a fault writes each position once: [a, a]"),
                StreamGuarantees.broken(stream("first", "a", "a"), stream("second"), stream("third", "a", "a")));
    }

    @Test
    void thatAStreamThatIsNoPrefixIsFound() {
        assertEquals(List.of("the stream of the run that ended early is a prefix of the stream without it: [b]"),
                StreamGuarantees.broken(stream("first", "a", "b"), stream("second", "b"), stream("third", "a", "b")));
        assertEquals(List.of("the stream of the run that ended early is a prefix of the stream without it: [a]"),
                StreamGuarantees.broken(stream("first", "a", "b"), List.of(message("a", "another", "second")),
                        stream("third", "a", "b")));
    }

    @Test
    void thatAResumeThatLeavesOutOrRepeatsAnEntryIsFound() {
        assertEquals(List.of("the resume completes the stream: [a, c]"),
                StreamGuarantees.broken(stream("first", "a", "b", "c"), stream("second", "a"),
                        stream("third", "a", "c")));
        assertEquals(List.of("the resume completes the stream: [a, a, b]"),
                StreamGuarantees.broken(stream("first", "a", "b"), stream("second", "a"),
                        stream("third", "a", "a", "b")));
    }
}
