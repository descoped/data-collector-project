package io.descoped.dc.testkit;

import io.descoped.dc.testkit.content.RefusingContentStore;
import io.descoped.dc.testkit.connector.ConnectorContract;
import io.descoped.dc.testkit.connector.ConnectorGrammarContract;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.SimulatedSource;
import io.descoped.dc.testkit.simulator.SourceExchange;
import io.descoped.dc.testkit.simulator.SourceHost;
import io.descoped.dc.testkit.stream.StreamSnapshot;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * The signatures of the kit, which is stable (docs/developer/testkit.md): types of the JDK, of the plug-in API, of
 * the embedding API of core and of the kit, and no class of the engine.
 */
class TestKitApiTest {

    static final List<Class<?>> API = List.of(SpecificationCase.class, Run.class, Ending.class, Message.class,
            StreamGuarantees.class, ConnectorGrammarContract.class, ConnectorContract.class, ScriptedSource.class,
            ScriptedSource.Answer.class, ScriptedSource.Received.class, ScriptedSource.Hold.class, SimulatedSource.class,
            SourceExchange.class, SourceHost.class, RefusingContentStore.class, StreamSnapshot.class);

    static final List<String> PACKAGES = List.of("java.", "io.descoped.dc.api.", "io.descoped.dc.core.executor.",
            "io.descoped.dc.testkit.");

    @Test
    void thatNoSignatureHasATypeOfTheEngine() {
        List<String> found = new ArrayList<>();
        for (Class<?> type : API) {
            for (Method method : type.getDeclaredMethods()) {
                if (seen(method.getModifiers()) && !method.isSynthetic()) {
                    Stream.concat(Stream.of(method.getGenericReturnType()),
                            Stream.of(method.getGenericParameterTypes()))
                            .forEach(of -> check(of, type.getSimpleName() + "." + method.getName(), found));
                }
            }
            for (Constructor<?> constructor : type.getDeclaredConstructors()) {
                if (seen(constructor.getModifiers())) {
                    Stream.of(constructor.getGenericParameterTypes())
                            .forEach(of -> check(of, type.getSimpleName(), found));
                }
            }
        }
        assertEquals(List.of(), found);
    }

    private static boolean seen(int modifiers) {
        return Modifier.isPublic(modifiers) || Modifier.isProtected(modifiers);
    }

    private static void check(Type type, String where, List<String> found) {
        switch (type) {
            case Class<?> of when of.isArray() -> check(of.getComponentType(), where, found);
            case Class<?> of when of.isPrimitive() -> {
                // a primitive belongs to no library
            }
            case Class<?> of -> {
                if (PACKAGES.stream().noneMatch(of.getName()::startsWith)) {
                    found.add(where + " has " + of.getName());
                }
            }
            case ParameterizedType of -> {
                check(of.getRawType(), where, found);
                Stream.of(of.getActualTypeArguments()).forEach(argument -> check(argument, where, found));
            }
            case WildcardType of -> {
                Stream.of(of.getUpperBounds()).forEach(bound -> check(bound, where, found));
                Stream.of(of.getLowerBounds()).forEach(bound -> check(bound, where, found));
            }
            default -> {
                // a type variable of the method
            }
        }
    }
}
