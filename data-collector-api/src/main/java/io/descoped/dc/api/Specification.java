package io.descoped.dc.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;
import io.descoped.dc.api.node.FlowContext;
import io.descoped.dc.api.node.Node;
import io.descoped.dc.api.node.Security;
import io.descoped.dc.api.node.builder.AbstractBuilder;
import io.descoped.dc.api.node.builder.NodeBuilderDeserializer;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.api.util.JsonParser;

import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A built specification: its id, name, context and security, its functions and the id of the one it starts at. It is
 * immutable, so one specification can be run any number of times, also by several workers at once.
 *
 * @param id              the specification id
 * @param name            the specification's name
 * @param flowContext     the context: the request headers, variables and global state, the topic among it
 * @param security        the security: the SSL bundle and the identities
 * @param startFunctionId the id of the function the specification starts at
 * @param functions       the functions by id, in the order they were declared
 */
public record Specification(String id, String name, FlowContext flowContext, Security security, String startFunctionId,
                            Map<String, Node> functions) {

    /**
     * Creates a specification, with an unmodifiable copy of the functions, in the order given.
     *
     * @param id              the specification id
     * @param name            the name
     * @param flowContext     the context: headers, variables and global state
     * @param security        the security
     * @param startFunctionId the id of the function the specification starts at
     * @param functions       the functions by id, in the order they were declared
     * @throws NullPointerException if {@code functions} is {@code null}
     */
    public Specification {
        functions = Collections.unmodifiableMap(new LinkedHashMap<>(functions));
    }

    /**
     * Starts a specification builder.
     *
     * @param specificationId the specification id
     * @param name            the name
     * @param startFunction   the id of the node the specification starts from
     * @return the builder
     */
    public static SpecificationBuilder start(String specificationId, String name, String startFunction) {
        return new SpecificationBuilder(specificationId, name, startFunction);
    }

    /**
     * Reads a specification builder from JSON or YAML.
     *
     * @param source the JSON or YAML
     * @return the builder
     * @throws RuntimeException if the source cannot be read
     */
    public static SpecificationBuilder deserialize(String source) {
        return deserialize(source, SpecificationBuilder.class);
    }

    /**
     * Reads a builder of a given type from JSON or YAML.
     *
     * @param source       the JSON or YAML
     * @param builderClass the builder type
     * @param <R>          the builder type
     * @return the builder
     * @throws RuntimeException if the source cannot be read
     */
    public static <R extends AbstractBuilder> R deserialize(String source, Class<R> builderClass) {
        try {
            return BuilderMapper.MAPPER.readValue(source, builderClass);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * The function the specification starts at.
     *
     * @return the function, or {@code null} if the specification has no function with the start function's id
     */
    public Node startFunction() {
        return functions.get(startFunctionId);
    }

    /**
     * The id, the name, the start function's id and the ids of the functions, never a node: a node holds URLs,
     * header values and bodies.
     *
     * @return the text
     */
    @Override
    public String toString() {
        return "Specification[id=" + id + ", name=" + name + ", startFunctionId=" + startFunctionId
                + ", functions=" + functions.keySet() + "]";
    }

    // the mapper that reads builders: a copy of the YAML mapper with the builder deserializer, made once. The shared
    // mapper is not touched, so reading a specification registers nothing on it
    private static final class BuilderMapper {
        static final ObjectMapper MAPPER = JsonParser.createYamlParser().mapper().copy()
                .registerModule(new SimpleModule().addDeserializer(AbstractBuilder.class, new NodeBuilderDeserializer()));
    }
}
