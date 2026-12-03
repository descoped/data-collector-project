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
 */
public class Specification {

    private final String specificationId;
    private final String name;
    private final FlowContext flowContext;
    private final Security security;
    private final String startFunctionId;
    private final Map<String, Node> functions;

    private Specification(String specificationId, String name, FlowContext flowContext, Security security, String startFunctionId, Map<String, Node> functions) {
        this.specificationId = specificationId;
        this.name = name;
        this.flowContext = flowContext;
        this.security = security;
        this.startFunctionId = startFunctionId;
        this.functions = Collections.unmodifiableMap(new LinkedHashMap<>(functions));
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
     * Creates a specification.
     *
     * @param specificationId the specification id
     * @param name            the name
     * @param flowContext     the context: headers, variables and global state
     * @param security        the security
     * @param startFunctionId the id of the function the specification starts at
     * @param functions       the functions by id, in the order they were declared; copied
     * @return the specification
     */
    public static Specification create(String specificationId, String name, FlowContext flowContext, Security security, String startFunctionId, Map<String, Node> functions) {
        return new Specification(specificationId, name, flowContext, security, startFunctionId, functions);
    }

    /**
     * The specification id.
     *
     * @return the id
     */
    public String id() {
        return specificationId;
    }

    /**
     * The specification's name.
     *
     * @return the name
     */
    public String name() {
        return name;
    }

    /**
     * The id of the function the specification starts at.
     *
     * @return the id
     */
    public String startFunctionId() {
        return startFunctionId;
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
     * The functions, by id, in the order they were declared.
     *
     * @return the functions, unmodifiable
     */
    public Map<String, Node> functions() {
        return functions;
    }

    /**
     * The context: the request headers, variables and global state, the topic among it.
     *
     * @return the context
     */
    public FlowContext flowContext() {
        return flowContext;
    }

    /**
     * The security: the SSL bundle and the identities.
     *
     * @return the security
     */
    public Security security() {
        return security;
    }

    // the mapper that reads builders: a copy of the YAML mapper with the builder deserializer, made once. The shared
    // mapper is not touched, so reading a specification registers nothing on it
    private static final class BuilderMapper {
        static final ObjectMapper MAPPER = JsonParser.createYamlParser().mapper().copy()
                .registerModule(new SimpleModule().addDeserializer(AbstractBuilder.class, new NodeBuilderDeserializer()));
    }
}
