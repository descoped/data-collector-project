package io.descoped.dc.core;

import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.inject.Inject;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The defaults of a task in the configuration ({@code data.collector.task.limit}, {@code .read-ahead} and
 * {@code .debug}) are checked as a whole, as a server checks them when it starts, and when a worker is built; a wrong
 * one is refused with a message that names the key and what it takes, never the value. The builder's own limit and
 * read-ahead are refused below 1 and below 0.
 */
@ExtendWith(TestServerExtension.class)
class TaskDefaultsTest {

    static final String TEXT = """
            specification DEFAULTS "task defaults" {
              uses api 1, jq 1
              topic "defaults"

              get list "https://source.test/items" {
                items jq '.items[]' key jq '.id' {
                  store item
                }
              }
            }
            """;

    @Inject
    TestServer testServer;

    // defaults that are set and good, blank, or not set pass
    @Test
    void thatGoodDefaultsPass() {
        Map<String, String> set = Map.of(Worker.WorkerBuilder.TASK_LIMIT, "1",
                Worker.WorkerBuilder.TASK_READ_AHEAD, "0", Worker.WorkerBuilder.TASK_DEBUG, "false");
        Map<String, String> blank = Map.of(Worker.WorkerBuilder.TASK_LIMIT, " 25 ",
                Worker.WorkerBuilder.TASK_READ_AHEAD, "", Worker.WorkerBuilder.TASK_DEBUG, "true");
        assertDoesNotThrow(() -> Worker.WorkerBuilder.requireTaskDefaults(Map.of()));
        assertDoesNotThrow(() -> Worker.WorkerBuilder.requireTaskDefaults(set));
        assertDoesNotThrow(() -> Worker.WorkerBuilder.requireTaskDefaults(blank));
    }

    // a default that its key does not take is refused, the message naming the key and what it takes, with no cause
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "data.collector.task.limit|0|The configuration key data.collector.task.limit takes a whole number from 1",
            "data.collector.task.limit|many-4711|The configuration key data.collector.task.limit takes a whole number from 1",
            "data.collector.task.limit|99999999999|The configuration key data.collector.task.limit takes a whole number from 1",
            "data.collector.task.read-ahead|-1|The configuration key data.collector.task.read-ahead takes a whole number from 0",
            "data.collector.task.read-ahead|2.5|The configuration key data.collector.task.read-ahead takes a whole number from 0",
            "data.collector.task.debug|yes-4711|The configuration key data.collector.task.debug takes true or false",
            "data.collector.task.debug|TRUE|The configuration key data.collector.task.debug takes true or false"
    })
    void thatAWrongDefaultIsRefusedByItsKey(String key, String value, String message) {
        Map<String, String> defaults = Map.of(key, value);
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> Worker.WorkerBuilder.requireTaskDefaults(defaults));

        assertEquals(message, refused.getMessage());
        assertNull(refused.getCause(), "no parser's message is carried along");
    }

    // a worker built with a wrong default is refused the same way
    @Test
    void thatAWorkerIsNotBuiltWithAWrongDefault() {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().configure(Worker.WorkerBuilder.TASK_DEBUG, "on");

            IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                    () -> engineCase.buildOnly(TEXT));
            assertEquals("The configuration key data.collector.task.debug takes true or false", refused.getMessage());
        }
    }

    // the builder refuses a limit below 1 as it refuses a read-ahead below 0
    @Test
    void thatTheBuilderRefusesALimitBelowOneAndAReadAheadBelowZero() {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().stopAtNumberOfIterations(0);
            assertEquals("The limit is less than 1",
                    assertThrows(IllegalArgumentException.class, () -> engineCase.buildOnly(TEXT)).getMessage());
        }
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().readAhead(-1);
            assertEquals("The read-ahead is less than 0",
                    assertThrows(IllegalArgumentException.class, () -> engineCase.buildOnly(TEXT)).getMessage());
        }
    }
}
