package io.descoped.dc.server.content;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The dump of a topic writes positions and keys, which come from the source's data, as single file names.
 */
class TopicDumpFileNameTest {

    @Test
    void thatPlainNamesAreKept() {
        assertEquals("1234", TopicDumpService.fileName("1234"));
        assertEquals("entry", TopicDumpService.fileName("entry"));
        assertEquals("2020-01-01T00.00_a-b", TopicDumpService.fileName("2020-01-01T00.00_a-b"));
    }

    @Test
    void thatSeparatorsAndDotNamesCannotLeaveTheDirectory() {
        assertEquals("..%2F..%2Fopt%2Fdc%2Fx", TopicDumpService.fileName("../../opt/dc/x"));
        assertEquals("%2Fetc%2Fpasswd", TopicDumpService.fileName("/etc/passwd"));
        assertEquals("C%3A%5Cx", TopicDumpService.fileName("C:\\x"));
        assertEquals("%2E%2E", TopicDumpService.fileName(".."));
        assertEquals("%2E", TopicDumpService.fileName("."));
    }
}
