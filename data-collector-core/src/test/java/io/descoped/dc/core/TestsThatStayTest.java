package io.descoped.dc.core;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every test file is one of two kinds: it stays, and names nothing of today's engine, so it runs on both engines and
 * outlives today's engine; or it goes with today's engine, and is in {@link #GOES}. The test reads the test sources of
 * every module (and the main sources of data-collector-testutils, which only tests use) and fails when a file that is
 * not in {@link #GOES} names a node, a builder, the node-built specification, an execution context, the plan of
 * nodes, a handler, the lowering, a class of today's executor or a call of {@code context()}. When today's engine is
 * deleted, the files of {@link #GOES} are deleted with it, and this test too.
 * <p>
 * {@link #PROCESSORS} is the list of the files that stay and hold processors: a processor implements
 * {@code process(ExecutionContext)}, which today's engine calls, until that method goes from {@code Processor}. Such
 * a file names nothing else of today's engine; when today's engine is deleted, that method is deleted from each
 * processor of the file.
 */
class TestsThatStayTest {

    /**
     * What today's engine is made of, as a test source names it.
     */
    static final Pattern TODAYS_ENGINE = Pattern.compile(
            "io\\.descoped\\.dc\\.api\\.node\\b"
                    + "|io\\.descoped\\.dc\\.api\\.context\\b"
                    + "|io\\.descoped\\.dc\\.api\\.Specification\\b"
                    + "|io\\.descoped\\.dc\\.core\\.handler\\b"
                    + "|io\\.descoped\\.dc\\.core\\.lower\\b"
                    + "|\\bSpecification\\.start\\("
                    + "|import (static )?io\\.descoped\\.dc\\.(api|core\\.executor)\\.\\*;"
                    + "|\\b(Builders|ExecutionContext|Executor|Plans|Plan|PlanStep|PlanSteps|Compilation|CompiledPlan"
                    + "|FixedThreadPool|WorkerTasks|SpecificationRun|NodeEngineRun|ModelDump|NodeWalker"
                    + "|Lowering|LoweredSpecification|LoweredExamples)\\b"
                    + "|\\.getSpecification\\(\\)|\\.plan\\(\\)|\\.context\\(\\)");

    // what a processor names of today's engine: the method that takes and gives an execution context
    private static final Pattern PROCESSOR_METHOD = Pattern.compile(
            " (ExecutionContext|io\\.descoped\\.dc\\.api\\.context)$");

    // a file of the package of the node-built specification names it without an import
    private static final Pattern API_PACKAGE = Pattern.compile("(?m)^package io\\.descoped\\.dc\\.api;");
    private static final Pattern SPECIFICATION = Pattern.compile("\\bSpecification\\b");
    private static final String MODEL_SPECIFICATION = "import io.descoped.dc.api.model.Specification;";

    private static final String API = "data-collector-api/src/test/java/io/descoped/dc/api/";
    private static final String CORE = "data-collector-core/src/test/java/io/descoped/dc/core/";
    private static final String TESTUTILS = "data-collector-testutils/src/";

    /**
     * The files that go with today's engine, by the reason they go.
     */
    static final Map<String, List<String>> GOES = goes();

    /**
     * The files that stay and hold processors, whose method of today's engine goes with it.
     */
    static final List<String> PROCESSORS = List.of(
            CORE + "TestProcessors.java",
            TESTUTILS + "test/java/io/descoped/dc/test/providers/TestProviders.java");

    private static Map<String, List<String>> goes() {
        Map<String, List<String>> goes = new LinkedHashMap<>();
        goes.put("tests of the nodes and their builders", List.of(
                API + "ModelDumpTest.java",
                API + "node/NodeRecordsTest.java",
                API + "node/NodeWalkerTest.java",
                TESTUTILS + "test/java/io/descoped/dc/test/providers/ProcessNodeTest.java"));
        goes.put("tests of the execution context", List.of(
                API + "context/ExecutionContextTest.java"));
        goes.put("tests of the plan of nodes, and of what the check and the builder make for today's engine", List.of(
                API + "plan/PlansTest.java",
                CORE + "executor/SpecificationCheckOldEngineTest.java",
                CORE + "executor/WorkerOldEngineTest.java"));
        goes.put("tests of the handlers, and the helper that gives them the plan step of a node", List.of(
                CORE + "handler/BodyPublisherHandlerTest.java",
                CORE + "handler/HandlersTest.java",
                CORE + "handler/HttpStatusValidationHandlerTest.java",
                CORE + "handler/PrefetchAlgorithmTest.java",
                CORE + "handler/ProcessHandlerTest.java",
                CORE + "handler/QueriesTest.java",
                CORE + "handler/QueryResultHandlersTest.java",
                CORE + "handler/RegExHandlerTest.java",
                TESTUTILS + "main/java/io/descoped/dc/test/plan/PlanSteps.java"));
        goes.put("tests of the lowering, and the helper that lowers the examples", List.of(
                CORE + "lower/ExampleLoweringTest.java",
                CORE + "lower/LoweredExamples.java",
                CORE + "lower/LoweringChecksTest.java",
                CORE + "lower/LoweringDiagnosticsTest.java",
                CORE + "lower/LoweringRulesTest.java"));
        goes.put("tests of the thread pool and the run value of today's engine", List.of(
                CORE + "CompletableTest.java",
                CORE + "executor/FixedThreadPoolTest.java",
                CORE + "executor/SpecificationRunTest.java"));
        goes.put("pins of today's engine only", List.of(
                CORE + "OldEngineEventsPinsTest.java",
                CORE + "OldEngineOnlyPinsTest.java",
                CORE + "health/InterruptedRequestTest.java"));
        goes.put("tests that name what they forbid or compare with today's engine", List.of(
                CORE + "TestsThatStayTest.java",
                CORE + "EngineComparisonTest.java",
                CORE + "compile/CompiledModelEqualityTest.java",
                CORE + "compile/ModelPathBoundaryTest.java",
                CORE + "engine/EngineBoundaryTest.java",
                CORE + "executor/ModelWorkerShellTest.java"));
        return goes;
    }

    // the test sources of every module, and the main sources of testutils, as paths from the repository's root
    // a folder whose name starts with a dot, and a folder of build output, is not walked into
    static List<String> sources() throws IOException {
        Path root = BrregGoldenRunTest.REPOSITORY;
        List<String> sources = new ArrayList<>();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path folder, BasicFileAttributes attributes) {
                String name = folder.getFileName().toString();
                boolean skipped = !folder.equals(root)
                        && (name.startsWith(".") || name.equals("target") || name.equals("node_modules"));
                return skipped ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path path, BasicFileAttributes attributes) {
                String file = root.relativize(path).toString().replace('\\', '/');
                if (file.endsWith(".java")
                        && (file.contains("/src/test/java/") || file.startsWith(TESTUTILS + "main/java/"))) {
                    sources.add(file);
                }
                return FileVisitResult.CONTINUE;
            }
        });
        return sources.stream().sorted().toList();
    }

    // each line of a file that names something of the pattern, as file:line and what it names
    static List<String> named(String file, Pattern pattern) throws IOException {
        List<String> named = new ArrayList<>();
        List<String> lines = Files.readAllLines(BrregGoldenRunTest.REPOSITORY.resolve(file));
        for (int index = 0; index < lines.size(); index++) {
            Matcher matcher = pattern.matcher(lines.get(index));
            while (matcher.find()) {
                named.add(file + ":" + (index + 1) + " " + matcher.group());
            }
        }
        return named;
    }

    // what a file of processors names of today's engine besides the method of today's engine
    static List<String> namedBesidesTheProcessorMethod(String file) throws IOException {
        return named(file, TODAYS_ENGINE).stream().filter(named -> !PROCESSOR_METHOD.matcher(named).find()).toList();
    }

    // whether a file of the package io.descoped.dc.api names Specification and does not import the model's: it names
    // the node-built one, which needs no import there
    static boolean namesTheNodeBuiltSpecification(String source) {
        return API_PACKAGE.matcher(source).find() && SPECIFICATION.matcher(source).find()
                && !source.contains(MODEL_SPECIFICATION);
    }

    @Test
    void aTestThatStaysNamesNothingOfTodaysEngine() throws IOException {
        List<String> sources = sources();
        assertTrue(sources.size() > 300, "the test sources are found: " + sources.size());
        List<String> goes = GOES.values().stream().flatMap(List::stream).toList();

        List<String> named = new ArrayList<>();
        for (String file : sources) {
            if (PROCESSORS.contains(file)) {
                named.addAll(namedBesidesTheProcessorMethod(file));
            } else if (!goes.contains(file)) {
                named.addAll(named(file, TODAYS_ENGINE));
                if (namesTheNodeBuiltSpecification(Files.readString(BrregGoldenRunTest.REPOSITORY.resolve(file)))) {
                    named.add(file + " Specification of the package io.descoped.dc.api");
                }
            }
        }
        assertEquals(List.of(), named);
    }

    // a listed file exists, once, and names what it is listed for: a file that no longer does leaves its list
    @Test
    void everyListedFileExistsAndNamesWhatItIsListedFor() throws IOException {
        List<String> sources = sources();
        List<String> listed = new ArrayList<>();
        GOES.values().forEach(listed::addAll);
        listed.addAll(PROCESSORS);
        assertEquals(listed.size(), new TreeSet<>(listed).size(), "a file is listed once");

        for (String file : listed) {
            assertTrue(sources.contains(file), file);
        }
        for (String file : GOES.values().stream().flatMap(List::stream).toList()) {
            assertFalse(named(file, TODAYS_ENGINE).isEmpty(), file);
        }
        for (String file : PROCESSORS) {
            assertTrue(named(file, TODAYS_ENGINE).stream().anyMatch(named -> PROCESSOR_METHOD.matcher(named).find()),
                    file);
        }
    }

    @Test
    void theCheckFindsEveryNameOfTodaysEngine() {
        List<String> lines = List.of(
                "import io.descoped.dc.api.node.Get;",
                "import io.descoped.dc.api.node.builder.GetBuilder;",
                "import static io.descoped.dc.api.Builders.get;",
                "Builders.xpath(\"/a\");",
                "import io.descoped.dc.api.Specification;",
                "Specification.start(\"id\", \"name\", \"page\")",
                "import io.descoped.dc.api.context.ExecutionContext;",
                "ExecutionContext context;",
                "import io.descoped.dc.api.plan.Plans;",
                "Plan plan;",
                "PlanStep step;",
                "PlanSteps.of(node);",
                "Compilation compilation;",
                "CompiledPlan.compile(plan);",
                "package io.descoped.dc.core.handler;",
                "import io.descoped.dc.core.lower.Lowering;",
                "Executor.execute(step, context);",
                "import io.descoped.dc.core.executor.Executor;",
                "Executor executor;",
                "import io.descoped.dc.api.*;",
                "import static io.descoped.dc.api.*;",
                "import io.descoped.dc.core.executor.*;",
                "FixedThreadPool pool;",
                "WorkerTasks tasks;",
                "SpecificationRun run;",
                "NodeEngineRun run;",
                "ModelDump.dump(specification);",
                "NodeWalker.walk(specification, visitor);",
                "LoweredSpecification lowered;",
                "LoweredExamples.lowered(document);",
                "builder.getSpecification();",
                "check.plan();",
                "worker.context().services().get(Client.class)",
                "ExecutionContext context = worker.context();",
                "observable.context().state(key)");
        for (String line : lines) {
            assertTrue(TODAYS_ENGINE.matcher(line).find(), line);
        }
        for (String line : List.of(
                "import io.descoped.dc.api.model.Specification;",
                "import io.descoped.dc.api.plan.Diagnostic;",
                "import io.descoped.dc.api.plan.PlanException;",
                "import io.descoped.dc.core.executor.CommittedPositions;",
                "import java.util.concurrent.ExecutorService;",
                "void thatOneSpecificationRunsTwiceInARow() {",
                "ModelDumpTest.class",
                "SpecificationSource.model(document);",
                "worker.services().get(Client.class)",
                "engineCase.source().requests()",
                "certificates.getCertificateContext(name)")) {
            assertFalse(TODAYS_ENGINE.matcher(line).find(), line);
        }
        assertTrue(PROCESSOR_METHOD.matcher("TestProcessors.java:6 io.descoped.dc.api.context").find());
        assertTrue(PROCESSOR_METHOD.matcher("TestProcessors.java:54 ExecutionContext").find());
        assertFalse(PROCESSOR_METHOD.matcher("TestProcessors.java:54 Builders").find());
        assertTrue(namesTheNodeBuiltSpecification("package io.descoped.dc.api;\n\nSpecification specification;\n"));
        assertFalse(namesTheNodeBuiltSpecification("package io.descoped.dc.api;\n\n" + MODEL_SPECIFICATION
                + "\n\nSpecification specification;\n"));
        assertFalse(namesTheNodeBuiltSpecification("package io.descoped.dc.api.ids;\n\nSpecification model;\n"));
    }
}
