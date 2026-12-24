package io.descoped.dc.testkit.contract;

import io.descoped.dc.api.Processor;
import io.descoped.dc.api.ProcessorProvider;
import io.descoped.dc.testkit.log.CapturedLog;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What every processor does, as tests: a provider's test class extends it, gives the provider and an input of the
 * kind its {@code process} step gets, and passes. dc relies on a processor in this way:
 * <ul>
 *     <li><b>dc can make it.</b> The provider has a name that is not blank and is the same each time it is asked, and
 *     its processor's class is public, not abstract, with a public constructor without parameters, since dc makes a
 *     new processor for each {@code process} step that runs. (That its package is exported or open to dc is held where
 *     it loads, by {@code PluginCheck}.)</li>
 *     <li><b>It gives variables.</b> {@code process} gives a map, never {@code null}, whose names are not
 *     {@code null}, and leaves its input as it was given.</li>
 *     <li><b>Many at once.</b> The items of a run run their processors on many threads at once, each its own
 *     processor: each gives what it gives alone.</li>
 *     <li><b>No secret in a log.</b> An input whose URL, headers, body and variables hold a secret is processed and
 *     no line of the plug-in's log, at any level, holds it.</li>
 * </ul>
 */
public abstract class ProcessorContract {

    private static final int THREADS = 8;

    /**
     * Creates the contract's tests.
     */
    protected ProcessorContract() {
        // the subclass gives the provider and the input
    }

    /**
     * The provider, made as dc makes it from the service loader.
     *
     * @return the provider
     */
    protected abstract ProcessorProvider provider();

    /**
     * An input of the kind the processor's step gets, in which the given text stands where a secret can be: in the
     * URL, a header, the body or a variable.
     *
     * @param secret a text no line of the log may hold
     * @return the input
     */
    protected abstract Processor.Input input(String secret);

    /**
     * The loggers whose lines the contract reads, at every level: the provider's package and those below it by
     * default.
     *
     * @return the names of the loggers
     */
    protected List<String> loggers() {
        return List.of(provider().getClass().getPackageName());
    }

    @Test
    void itHasANameAndAClassDcCanMake() throws Exception {
        ProcessorProvider provider = provider();
        String name = provider.name();
        assertNotNull(name, "the name");
        assertFalse(name.isBlank(), "the name is not blank");
        assertEquals(name, provider().name(), "the name is the same each time");
        Class<? extends Processor> type = provider.processorClass();
        assertNotNull(type, "the processor's class");
        assertTrue(Modifier.isPublic(type.getModifiers()), () -> type.getName() + " is public");
        assertFalse(Modifier.isAbstract(type.getModifiers()) || type.isInterface(),
                () -> type.getName() + " is a class dc can instantiate");
        Constructor<? extends Processor> constructor = type.getConstructor();
        assertTrue(Modifier.isPublic(constructor.getModifiers()), () -> type.getName() + "'s constructor is public");
        assertNotNull(constructor.newInstance());
    }

    @Test
    void itGivesVariablesAndLeavesItsInput() throws Exception {
        Processor.Input input = input(Leaks.secret());
        Processor.Input given = new Processor.Input(input.url(), input.status(), input.headers(), input.body(),
                input.variables());
        Map<String, Object> set = make().process(input);
        assertNotNull(set, "process returns a map");
        assertTrue(set.keySet().stream().noneMatch(Objects::isNull), "no name is null");
        assertEquals(given, input, "the input is unchanged");
    }

    @Test
    void manyRunAtOnceEachItsOwn() throws Exception {
        Processor.Input input = input(Leaks.secret());
        Map<String, Object> alone = make().process(input);
        List<Map<String, Object>> results = Collections.synchronizedList(new ArrayList<>());
        Concurrently.run(THREADS, thread -> results.add(make().process(input)));
        assertEquals(THREADS, results.size());
        results.forEach(result -> assertEquals(alone, result, "a processor run beside others returns what it returns"
                + " alone"));
    }

    @Test
    void noSecretOfItsInputIsLogged() throws Exception {
        String secret = Leaks.secret();
        try (CapturedLog log = CapturedLog.open(loggers().toArray(String[]::new))) {
            Processor processor = make();
            assertDoesNotThrow(() -> processor.process(input(secret)));
            Leaks.assertNotLogged(log, List.of(secret));
        }
    }

    private Processor make() throws Exception {
        return provider().processorClass().getConstructor().newInstance();
    }
}
