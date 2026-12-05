package io.descoped.dc.core.compile;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The path of a model to the engine that runs it stands on the model and plain values: the classes of that path that
 * today's path does not share (the compile of the model, the limits of dc, the run on the engine that runs the model
 * and the masked text of a model) name nothing of today's engine, its nodes, their builders, the lowering, the
 * handlers, the plan or its compile.
 */
class ModelPathBoundaryTest {

    private static final Path CORE = Path.of("src/main/java/io/descoped/dc/core");

    // the classes of the path of a model that today's path does not share
    static final List<Path> MODEL_PATH = List.of(
            CORE.resolve("compile/CompiledModel.java"),
            CORE.resolve("compile/ModelLimits.java"),
            CORE.resolve("compile/LimitCodes.java"),
            CORE.resolve("compile/ModelTexts.java"),
            CORE.resolve("compile/TextTable.java"),
            CORE.resolve("executor/ModelEngineRun.java"),
            CORE.resolve("executor/EngineObserverEvents.java"),
            CORE.resolve("executor/MaskedModel.java"));

    static final Pattern FORBIDDEN = Pattern.compile(
            "io\\.descoped\\.dc\\.api\\.node\\b"
                    + "|io\\.descoped\\.dc\\.core\\.lower\\b"
                    + "|io\\.descoped\\.dc\\.core\\.handler\\b"
                    + "|\\b(Builders|Plans|CompiledPlan|Executor|WorkerTasks|FixedThreadPool|SpecificationRun"
                    + "|Lowering|LoweredSpecification|NodeWalker)\\b");

    @Test
    void thePathOfAModelNamesNothingOfTodaysEngine() throws IOException {
        List<String> named = new ArrayList<>();
        for (Path file : MODEL_PATH) {
            assertTrue(Files.isRegularFile(file), "the source is found: " + file.toAbsolutePath());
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
                "Builders.get(\"page\");",
                "import io.descoped.dc.core.lower.Lowering;",
                "LoweredSpecification lowered;",
                "import io.descoped.dc.core.handler.ParallelHandler;",
                "Compilation compilation = Plans.compile(specification);",
                "CompiledPlan compiled;",
                "Executor.execute(node, context);",
                "WorkerTasks tasks;",
                "FixedThreadPool pool;",
                "SpecificationRun run;",
                "NodeWalker.walk(specification, visitor);");
        for (String line : lines) {
            assertTrue(FORBIDDEN.matcher(line).find(), line);
        }
        assertFalse(FORBIDDEN.matcher("import io.descoped.dc.api.model.Specification;").find());
        assertFalse(FORBIDDEN.matcher("import io.descoped.dc.core.engine.ModelEngine;").find());
    }
}
