package io.descoped.dc.api.node.builder;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.descoped.dc.api.http.Headers;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.BodyPublisher;
import io.descoped.dc.api.node.Node;
import io.descoped.dc.api.node.Template;
import io.descoped.dc.api.node.Post;
import io.descoped.dc.api.node.Validator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import static io.descoped.dc.api.Builders.status;

/**
 * Builds a {@link Post} operation: an HTTP POST request with headers and a body, response validators, and steps,
 * the pipes, that run on the response. Without a validator, the response must have status 200.
 */
@JsonDeserialize(using = NodeBuilderDeserializer.class)
public class PostBuilder extends OperationBuilder {

    @JsonUnwrapped(prefix = "request")
    Headers requestHeaders = new Headers();
    @JsonProperty("bodyPublisher")
    BodyPublisherBuilder bodyPublisherBuilder;
    @JsonProperty("responseValidators")
    List<LeafNodeBuilder> validators = new ArrayList<>();
    @JsonProperty("pipes")
    List<NodeBuilder> pipes = new ArrayList<>();
    @JsonProperty
    List<String> returnVariables = new ArrayList<>();

    PostBuilder() {
        super(BuilderType.Post);
    }

    /**
     * Creates the builder.
     *
     * @param id the operation's id, by which the specification refers to it as a function
     */
    public PostBuilder(String id) {
        super(BuilderType.Post);
        setId(id);
    }

    /**
     * Sets the operation's id.
     *
     * @param id the id
     * @return this builder
     */
    public PostBuilder id(String id) {
        setId(id);
        return this;
    }

    /**
     * Sets the request URL; it may contain expressions.
     *
     * @param urlString the URL
     * @return this builder
     */
    public PostBuilder url(String urlString) {
        this.url = urlString;
        return this;
    }

    /**
     * Adds a request header.
     *
     * @param name  the header's name
     * @param value the header's value
     * @return this builder
     */
    public PostBuilder header(String name, String value) {
        requestHeaders.put(name, value);
        return this;
    }

    /**
     * Sets the request body.
     *
     * @param bodyPublisherBuilder the body's builder
     * @return this builder
     */
    public PostBuilder data(BodyPublisherBuilder bodyPublisherBuilder) {
        this.bodyPublisherBuilder = bodyPublisherBuilder;
        return this;
    }

    /**
     * Adds a response validator, such as an {@link HttpStatusValidationBuilder}.
     *
     * @param validationBuilder the validator's builder
     * @return this builder
     */
    public PostBuilder validate(LeafNodeBuilder validationBuilder) {
        validators.add(validationBuilder);
        return this;
    }

    /**
     * Adds a step to run on the response.
     *
     * @param builder the step's builder
     * @return this builder
     */
    public PostBuilder pipe(NodeBuilder builder) {
        pipes.add(builder);
        return this;
    }

    /**
     * Adds names of variables the operation returns to its caller after its steps have run.
     *
     * @param variableKeys the variables' names
     * @return this builder
     */
    public PostBuilder returnVariables(String... variableKeys) {
        Collections.addAll(returnVariables, variableKeys);
        return this;
    }

    @SuppressWarnings("unchecked")
    @Override
    <R extends Base> R build(BuildContext buildContext) {
        BodyPublisher bodyPublisher = bodyPublisherBuilder == null ? null : bodyPublisherBuilder.build(buildContext);

        List<Validator> validatorNodes = new ArrayList<>();

        // the default http status validator when none is added; building does not add it to the builder
        List<LeafNodeBuilder> validatorBuilders = validators.isEmpty() ? List.of(status().success(200)) : validators;
        for (LeafNodeBuilder validatorBuilder : validatorBuilders) {
            Validator validator = validatorBuilder.build(buildContext);
            validatorNodes.add(validator);
        }

        List<Node> stepNodeList = new ArrayList<>();
        for (NodeBuilder stepBuilder : pipes) {
            Node stepNode = stepBuilder.build(buildContext);
            stepNodeList.add(stepNode);
        }

        return (R) new Post(getId(), url == null ? null : new Template(url), requestHeaders.asMap(), bodyPublisher,
                validatorNodes, stepNodeList, returnVariables);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        if (!super.equals(o)) return false;
        PostBuilder that = (PostBuilder) o;
        return Objects.equals(requestHeaders, that.requestHeaders) &&
                Objects.equals(bodyPublisherBuilder, that.bodyPublisherBuilder) &&
                Objects.equals(validators, that.validators) &&
                Objects.equals(pipes, that.pipes) &&
                Objects.equals(returnVariables, that.returnVariables);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), requestHeaders, bodyPublisherBuilder, validators, pipes, returnVariables);
    }

    @Override
    public String toString() {
        return "PostBuilder{" +
                "requestHeaders=" + requestHeaders +
                ", bodyPublisherBuilder=" + bodyPublisherBuilder +
                ", validators=" + validators +
                ", pipes=" + pipes +
                ", returnVariables=" + returnVariables +
                '}';
    }
}
