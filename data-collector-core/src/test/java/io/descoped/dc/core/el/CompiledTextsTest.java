package io.descoped.dc.core.el;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.plan.Plans;
import io.descoped.dc.core.executor.Worker;
import org.apache.commons.jexl3.JexlException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static io.descoped.dc.api.Builders.addContent;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.nextPage;
import static io.descoped.dc.api.Builders.paginate;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.sequence;
import static io.descoped.dc.api.Builders.whenVariableIsNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The table of compiled texts of a run: each text of a specification compiled once, shared by the threads of a run and
 * by the runs of one specification; a text of a step that is not reached is not evaluated, so one that does not parse
 * fails its step, not the worker's build.
 */
class CompiledTextsTest {

    static final String URL = "https://api.example.test/items?page=${fromPage}&pageSize=${pageSize}";

    // the function items is executed from two places, and ${position} is the position of addContent and of publish
    static Specification specification() {
        return Specification.start("TEXTS", "compiled texts", "start")
                .configure(context()
                        .topic("texts")
                        .variable("pageSize", "10")
                        .variable("first", "${cast.toLong(pageSize) + 1}"))
                .function(get("start")
                        .url("https://api.example.test/start")
                        .pipe(execute("loop"))
                        .pipe(execute("items")))
                .function(paginate("loop")
                        .variable("fromPage", "${nextPage}")
                        .iterate(execute("items"))
                        .until(whenVariableIsNull("nextPage")))
                .function(get("items")
                        .url(URL)
                        .header("x-page-size", "${pageSize}")
                        .pipe(sequence(jqpath(".items[]")).expected(jqpath(".id")))
                        .pipe(parallel(jqpath(".items[]"))
                                .variable("position", jqpath(".id"))
                                .pipe(addContent("${position}", "entry"))
                                .pipe(publish("${position}")))
                        .pipe(nextPage().output("nextPage", jqpath(".next")))
                        .returnVariables("nextPage"))
                .end();
    }

    @Test
    void thatTheTableHoldsEachTextOfASpecificationOnce() {
        CompiledTexts texts = CompiledTexts.of(Plans.compile(specification()).orElseThrow());

        assertEquals(Set.of("https://api.example.test/start", URL, "${pageSize}", ".items[]", ".id", ".next", "entry", "nextPage"),
                texts.templateTexts(), "the URLs, the header, the queries, the content key, the until variable");
        assertEquals(Set.of("${position}", "${nextPage}", "10", "${cast.toLong(pageSize) + 1}"),
                texts.expressionTexts(), "the position, the paginate's variable, the specification's variables");

        assertSame(texts.template(URL), texts.template(URL));
        assertSame(texts.expression("${position}"), texts.expression("${position}"));
        // a text the table does not hold, such as the value of a variable, is compiled each time and not kept
        assertNotSame(texts.template("${pageSize}-x"), texts.template("${pageSize}-x"));
        assertEquals(8, texts.templateTexts().size());
    }

    // the threads of two runs evaluate one compiled template at once, each in its own scope; two workers of one
    // specification run at once end to end in SharedSpecificationTest
    @Test
    @Timeout(60)
    void thatTheThreadsOfTwoRunsEvaluateOneCompiledTextAtOnce() throws Exception {
        CompiledTexts texts = CompiledTexts.of(Plans.compile(specification()).orElseThrow());
        CompiledTemplate url = texts.template(URL);
        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<List<String>>> results = new ArrayList<>();
            for (int thread = 0; thread < threads; thread++) {
                String pageSize = String.valueOf(thread);
                results.add(pool.submit(() -> {
                    start.await();
                    List<String> filled = new ArrayList<>();
                    for (int page = 0; page < 1000; page++) {
                        ExecutionContext context = new ExecutionContext.Builder()
                                .variables(Map.of("fromPage", page, "pageSize", pageSize))
                                .build();
                        filled.add(url.filledText(ExpressionScope.of(context)));
                    }
                    return filled;
                }));
            }
            start.countDown();
            for (int thread = 0; thread < threads; thread++) {
                List<String> filled = results.get(thread).get();
                for (int page = 0; page < 1000; page++) {
                    assertEquals("https://api.example.test/items?page=" + page + "&pageSize=" + thread, filled.get(page));
                }
            }
        }
    }

    // the URL of the start function does not parse: the worker is built, and the run fails at the step, with JEXL's
    // parsing error
    @Test
    void thatABrokenExpressionFailsAtItsStepAndNotAtBuild() {
        Specification broken = Specification.start("BROKEN", "a broken expression", "start")
                .configure(context().topic("broken"))
                .function(get("start").url("https://api.example.test/${cast.toLong(page) +}"))
                .end();
        Worker worker = Worker.newBuilder().specification(broken).build();
        assertNotNull(worker);

        RuntimeException failure = assertThrows(RuntimeException.class, worker::run);
        Throwable cause = failure;
        while (cause != null && !(cause instanceof JexlException.Parsing)) {
            cause = cause.getCause();
        }
        assertNotNull(cause, () -> "a parsing error: " + failure);
        assertEquals("@1:19 parsing error in '+'", cause.getMessage().substring(cause.getMessage().indexOf('@')));
    }
}
