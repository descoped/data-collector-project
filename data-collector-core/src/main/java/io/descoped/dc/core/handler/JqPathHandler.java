package io.descoped.dc.core.handler;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.handler.DocumentParserFeature;
import io.descoped.dc.api.node.JqPath;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.core.query.CompiledQueries;
import io.descoped.dc.core.query.QueryBindings;
import net.thisptr.jackson.jq.JsonQuery;
import net.thisptr.jackson.jq.Scope;
import net.thisptr.jackson.jq.exception.JsonQueryException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static java.util.Optional.ofNullable;

/**
 * Executes a {@code JqPath} query: applies the node's jq query (jq 1.6), compiled once for the run
 * ({@link CompiledQueries}), with its bindings set to the values of the run's variables ({@link QueryBindings}), to a
 * JSON document given as an {@code ObjectNode}, bytes or a string.
 */
public class JqPathHandler extends AbstractQueryHandler<JqPath> {

    private static final Logger LOG = LoggerFactory.getLogger(JqPathHandler.class);

    private final DocumentParserFeature jsonParser;

    /**
     * Creates the handler of a plan step.
     *
     * @param step the step to execute, whose node is of the handler's type
     */
    public JqPathHandler(PlanStep step) {
        super(step);
        jsonParser = Queries.parserFor(node.getClass());
    }

    // the query, compiled once for the run
    private JsonQuery query() {
        return queries().jq(node.expression());
    }

    // the scope of one evaluation: jq's built-in functions and the query's bound variables
    private Scope scope() {
        return QueryBindings.jq(node.bindings(), context().variables());
    }

    ObjectNode asDocument(Object data) {
        if (data instanceof ObjectNode objectNode) {
            return objectNode;

        } else if (data instanceof byte[] bytes) {
            return (ObjectNode) jsonParser.deserialize(bytes);

        } else if (data instanceof String text) {
            return (ObjectNode) jsonParser.deserialize(text.getBytes());

        } else {
            throw new IllegalArgumentException(String.format("Param value not supported [%s]: %s", data.getClass().getSimpleName(), data));
        }
    }

    @Override
    public List<?> evaluateList(Object data) {
        try {
            ObjectNode jsonNode = asDocument(data);
            if (jsonNode.isEmpty()) {
                return Collections.emptyList();
            }
            Scope childScope = scope();
            JsonQuery query = query();
            List<JsonNode> result = new ArrayList<>();
            query.apply(childScope, jsonNode, result::add);
            return result;
        } catch (JsonQueryException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public Object evaluateObject(Object data) {
        try {
            ObjectNode jsonNode = asDocument(data);
            Scope childScope = scope();
            JsonQuery query = query();
            AtomicReference<JsonNode> outputRef = new AtomicReference<>();
            query.apply(childScope, jsonNode, outputRef::set);
            return outputRef.get();
        } catch (JsonQueryException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public String evaluateStringLiteral(Object data) {
        JsonNode jsonNode = null;
        try {
            jsonNode = (data instanceof JsonNode dataNode) ? dataNode : asDocument(data);
            Scope childScope = scope();
            JsonQuery query = query();
            List<JsonNode> result = new ArrayList<>();
            query.apply(childScope, jsonNode, result::add);
            if (!result.isEmpty()) {
                JsonNode firstNode = result.get(0);
                switch (firstNode.getNodeType()) {
                    case NUMBER, STRING:
                        return firstNode.asText();

                    case NULL:
                        return null;

                    case ARRAY, BINARY, BOOLEAN, MISSING, OBJECT, POJO:
                    default: {
                        if (LOG.isErrorEnabled()) {
                            LOG.error("Expression: '{}' caused failure. Node-type {} is not valid for string literal => {}", node.expression(), firstNode.getNodeType(), firstNode);
                        }
                        return null;
                    }
                }
            }
            return null;

        } catch (JsonQueryException e) {
            // the document may hold a token, and jq's message may render a value from it: the message gives the kind
            // and size of the document, and jq's own message goes to DEBUG
            if (LOG.isDebugEnabled()) {
                LOG.debug("jq error with query \"{}\": {}", node.expression(), e.getMessage());
            }
            throw new IllegalStateException(e.getClass().getSimpleName() + " => Error with query: \"" + node.expression() + "\" " +
                    "on data: " + ofNullable(jsonNode).map(n -> n.getNodeType() + " of " + n.size() + " elements").orElse("none"));
        }
    }
}
