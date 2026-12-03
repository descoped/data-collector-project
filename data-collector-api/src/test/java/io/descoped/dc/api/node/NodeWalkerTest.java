package io.descoped.dc.api.node;

import io.descoped.dc.api.Specification;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.descoped.dc.api.Builders.console;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.forEach;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.paginate;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.whenVariableIsNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class NodeWalkerTest {

    static final String URL = "http://localhost/";

    // every kind the walker goes under: the steps of a Get, a ForEach and a Parallel, the targets of a Paginate, and
    // the function of an Execute. "shared" is executed from three places, and "unreached" from none
    static Specification specification() {
        return Specification.start("walk", "walk", "start")
                .function(get("start").url(URL)
                        .pipe(forEach(jqpath(".items"))
                                .pipe(execute("each")))
                        .pipe(parallel(jqpath(".list"))
                                .pipe(execute("shared"))
                                .pipe(publish("${position}")))
                        .pipe(execute("loop")))
                .function(paginate("loop")
                        .iterate(execute("page"))
                        .until(whenVariableIsNull("next")))
                .function(get("page").url(URL)
                        .pipe(execute("shared")))
                .function(get("each").url(URL)
                        .pipe(execute("shared")))
                .function(get("shared").url(URL)
                        .pipe(console()))
                .function(get("unreached").url(URL))
                .end();
    }

    // the node's kind, with its id or the id it executes
    static String label(Node node) {
        String kind = node.getClass().getInterfaces()[0].getSimpleName();
        return switch (node) {
            case NodeWithId withId -> kind + ":" + withId.id();
            case Execute execute -> kind + ":" + execute.executeId();
            default -> kind;
        };
    }

    static List<String> walk(Specification specification) {
        List<String> visited = new ArrayList<>();
        NodeWalker.walk(specification, node -> visited.add(label(node)));
        return visited;
    }

    // depth first, in pre-order; a function the walk has visited is not visited again, but each Execute of it is: the
    // walk tells functions apart by id, and two equal Execute nodes in two functions are both visited
    @Test
    void thatTheWalkVisitsEachFunctionOnceDepthFirstInPreOrder() {
        assertEquals(List.of(
                "Get:start",
                "ForEach",
                "Execute:each",
                "Get:each",
                "Execute:shared",
                "Get:shared",
                "Console",
                "Parallel",
                "Execute:shared",
                "Publish",
                "Execute:loop",
                "Paginate:loop",
                "Execute:page",
                "Get:page",
                "Execute:shared"
        ), walk(specification()));
    }

    @Test
    void thatTheWalkStartsAtTheFunctionItIsGiven() {
        List<String> visited = new ArrayList<>();
        NodeWalker.walk(specification(), "page", node -> visited.add(label(node)));
        assertEquals(List.of("Get:page", "Execute:shared", "Get:shared", "Console"), visited);
    }

    // end() refuses a cycle, so the functions of two specifications are put together into one that has a cycle
    @Test
    void thatTheWalkEndsOnFunctionsThatExecuteEachOtherInACycle() {
        Specification first = Specification.start("first", "first", "a")
                .function(get("a").url(URL).pipe(execute("b")))
                .function(get("b").url(URL))
                .end();
        Specification second = Specification.start("second", "second", "b")
                .function(get("b").url(URL).pipe(execute("a")))
                .function(get("a").url(URL))
                .end();
        Map<String, Node> functions = new LinkedHashMap<>();
        functions.put("a", first.functions().get("a"));
        functions.put("b", second.functions().get("b"));
        Specification cycle = Specification.create("cycle", "cycle", first.flowContext(), first.security(), "a", functions);

        assertEquals(List.of("Get:a", "Execute:b", "Get:b", "Execute:a"), walk(cycle));
    }

    @Test
    void thatAFunctionMissingFromTheTableIsRefused() {
        Specification specification = specification();
        assertThrows(IllegalArgumentException.class, () -> NodeWalker.walk(specification, "no-such-function", node -> {
        }));
    }
}
