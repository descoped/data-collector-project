package io.descoped.dc.core.engine;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The engine that runs the model stands on plain values: its sources name nothing of today's engine, its nodes, their
 * builders, their contexts or the lowering.
 */
class EngineBoundaryTest {

    private static final Path SOURCES = Path.of("src/main/java/io/descoped/dc/core/engine");

    private static final Pattern FORBIDDEN = Pattern.compile(
            "io\\.descoped\\.dc\\.api\\.node\\b"
                    + "|io\\.descoped\\.dc\\.api\\.context\\b"
                    + "|io\\.descoped\\.dc\\.core\\.handler\\b"
                    + "|io\\.descoped\\.dc\\.core\\.lower\\b"
                    + "|\\b(Builders|ExecutionContext|PageContext|Executor|WorkerTasks|FixedThreadPool|PaginationLifecycle)\\b");

    @Test
    void theEngineNamesNothingOfTodaysEngine() throws IOException {
        List<Path> files;
        try (Stream<Path> walk = Files.walk(SOURCES)) {
            files = walk.filter(file -> file.toString().endsWith(".java")).sorted().toList();
        }
        assertTrue(files.size() > 10, "the engine's sources are found: " + SOURCES.toAbsolutePath());

        List<String> named = new ArrayList<>();
        for (Path file : files) {
            List<String> lines = Files.readAllLines(file);
            for (int index = 0; index < lines.size(); index++) {
                Matcher matcher = FORBIDDEN.matcher(lines.get(index));
                while (matcher.find()) {
                    named.add(file.getFileName() + ":" + (index + 1) + " " + matcher.group());
                }
            }
        }
        assertEquals(List.of(), named);
    }

    @Test
    void theCheckFindsEveryForbiddenName() {
        List<String> lines = List.of(
                "import io.descoped.dc.api.node.Get;",
                "import io.descoped.dc.api.node.builder.GetBuilder;",
                "import io.descoped.dc.api.context.ExecutionContext;",
                "PageContext page;",
                "Builders.get(\"page\");",
                "import io.descoped.dc.core.handler.Handlers;",
                "import io.descoped.dc.core.lower.Lowering;",
                "Executor.execute(node, context);",
                "WorkerTasks tasks;",
                "FixedThreadPool pool;",
                "PaginationLifecycle lifecycle;");
        for (String line : lines) {
            assertTrue(FORBIDDEN.matcher(line).find(), line);
        }
        assertFalse(FORBIDDEN.matcher("import io.descoped.dc.core.executor.CommittedPositions;").find());
    }
}
