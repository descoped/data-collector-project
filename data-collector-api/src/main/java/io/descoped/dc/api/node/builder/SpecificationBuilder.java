package io.descoped.dc.api.node.builder;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.descoped.dc.api.Specification;
import io.descoped.dc.api.node.Configuration;
import io.descoped.dc.api.node.FlowContext;
import io.descoped.dc.api.node.Node;
import io.descoped.dc.api.node.Security;
import io.descoped.dc.api.util.JsonParser;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Builds a {@link Specification}: its id, name, configuration and functions (the nodes with ids), and the function
 * the execution starts at. It serializes to JSON or YAML and is read back with {@link NodeBuilderDeserializer}.
 */
@JsonDeserialize(using = NodeBuilderDeserializer.class)
public class SpecificationBuilder extends AbstractBuilder {

    @JsonProperty("id")
    final String specificationId;
    @JsonProperty
    final String name;
    @JsonProperty
    final String startFunctionId;

    @JsonProperty("configure")
    List<ConfigurationBuilder> configurationBuilders = new ArrayList<>();
    @JsonProperty("functions")
    Map<String, NodeBuilder> nodeBuilderById = new LinkedHashMap<>();

    /**
     * Creates the builder.
     *
     * @param specificationId the specification's id
     * @param name            the specification's name
     * @param startFunctionId the id of the function the execution starts at
     */
    public SpecificationBuilder(String specificationId, String name, String startFunctionId) {
        super(BuilderType.Specification);
        this.specificationId = specificationId;
        this.name = name;
        this.startFunctionId = startFunctionId;
    }

    /**
     * The specification's id.
     *
     * @return the id
     */
    public String getId() {
        return specificationId;
    }

    /**
     * The specification's name.
     *
     * @return the name
     */
    public String getName() {
        return name;
    }

    /**
     * Adds a configuration section, such as the specification's context or security.
     *
     * @param builder the configuration's builder
     * @return this builder
     */
    public SpecificationBuilder configure(ConfigurationBuilder builder) {
        configurationBuilders.add(builder);
        return this;
    }

    /**
     * Adds a function under its id, replacing an earlier one with the same id.
     *
     * @param builder the function's builder; its id must be set
     * @return this builder
     */
    public SpecificationBuilder function(NodeWithIdBuilder builder) {
        nodeBuilderById.put(builder.getId(), builder);
        return this;
    }

    /**
     * Builds the specification: first the configuration sections, then every function, in the order they were added.
     * A specification without a context gets one with the topic {@code topic}, and one without security gets an empty
     * one. The built specification is immutable, so any number of runs can share it.
     *
     * @return the specification
     * @throws IllegalStateException if an {@code Execute} names a function the specification does not have, or the
     *                               functions execute each other in a cycle
     */
    public Specification end() {
        FlowContext flowContext = null;
        Security security = null;
        for (ConfigurationBuilder configurationBuilder : configurationBuilders) {
            Configuration configuration = configurationBuilder.build(BuildContext.empty());
            if (configuration instanceof FlowContext context) {
                flowContext = context;
            } else if (configuration instanceof Security securityConfiguration) {
                security = securityConfiguration;
            }
        }
        if (flowContext == null) {
            flowContext = new SpecificationContextBuilder().topic("topic").build(BuildContext.empty());
        }
        if (security == null) {
            security = new SecurityBuilder().build(BuildContext.empty());
        }

        BuildContext buildContext = BuildContext.of(nodeBuilderById, security);
        for (Map.Entry<String, NodeBuilder> entry : nodeBuilderById.entrySet()) {
            buildContext.buildingFunction(entry.getKey());
            Node function = entry.getValue().build(buildContext);
            buildContext.cacheInstance(entry.getKey(), function);
        }
        refuseCycle(buildContext.executeIdsByFunctionId());

        return Specification.create(specificationId, name, flowContext, security, startFunctionId, buildContext.nodeInstanceById());
    }

    // a function that reaches itself through Execute nodes would run until the stack overflows
    private static void refuseCycle(Map<String, List<String>> executeIdsByFunctionId) {
        Set<String> done = new HashSet<>();
        for (String functionId : executeIdsByFunctionId.keySet()) {
            List<String> cycle = cycleFrom(functionId, executeIdsByFunctionId, new ArrayList<>(), done);
            if (!cycle.isEmpty()) {
                throw new IllegalStateException("The functions execute each other in a cycle: " + String.join(" -> ", cycle));
            }
        }
    }

    // depth first from a function along its Execute nodes; the cycle found, from the function it closes on, or an empty list
    private static List<String> cycleFrom(String functionId, Map<String, List<String>> executeIdsByFunctionId, List<String> path, Set<String> done) {
        int index = path.indexOf(functionId);
        if (index >= 0) {
            List<String> cycle = new ArrayList<>(path.subList(index, path.size()));
            cycle.add(functionId);
            return cycle;
        }
        if (done.contains(functionId)) {
            return List.of();
        }
        path.add(functionId);
        for (String executeId : executeIdsByFunctionId.getOrDefault(functionId, List.of())) {
            List<String> cycle = cycleFrom(executeId, executeIdsByFunctionId, path, done);
            if (!cycle.isEmpty()) {
                return cycle;
            }
        }
        path.removeLast();
        done.add(functionId);
        return List.of();
    }

    /**
     * The builder of a function.
     *
     * @param nodeId the function's id
     * @return the builder
     * @throws java.util.NoSuchElementException if no function has that id
     */
    public NodeBuilder get(String nodeId) {
        return Optional.ofNullable(nodeBuilderById.get(nodeId)).orElseThrow();
    }

    /**
     * Serializes this builder to pretty-printed JSON.
     *
     * @return the JSON
     */
    public String serialize() {
        return JsonParser.createJsonParser().toPrettyJSON(this);
    }

    /**
     * Serializes this builder to YAML.
     *
     * @return the YAML
     */
    public String serializeAsYaml() {
        return JsonParser.createYamlParser().toPrettyJSON(this);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        if (!super.equals(o)) return false;
        SpecificationBuilder that = (SpecificationBuilder) o;
        return specificationId.equals(that.specificationId) &&
                name.equals(that.name) &&
                startFunctionId.equals(that.startFunctionId) &&
                Objects.equals(configurationBuilders, that.configurationBuilders) &&
                Objects.equals(nodeBuilderById, that.nodeBuilderById);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), specificationId, name, startFunctionId, configurationBuilders, nodeBuilderById);
    }

    @Override
    public String toString() {
        return "SpecificationBuilder{" +
                "specificationId='" + specificationId + '\'' +
                ", name='" + name + '\'' +
                ", startFunctionId='" + startFunctionId + '\'' +
                '}';
    }
}
