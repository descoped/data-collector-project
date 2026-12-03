package io.descoped.dc.api;

import io.descoped.dc.api.http.HttpStatus;
import io.descoped.dc.api.node.AddContent;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.Body;
import io.descoped.dc.api.node.BodyContains;
import io.descoped.dc.api.node.BodyPart;
import io.descoped.dc.api.node.BodyPublisher;
import io.descoped.dc.api.node.BodyPublisherProducer;
import io.descoped.dc.api.node.Condition;
import io.descoped.dc.api.node.Console;
import io.descoped.dc.api.node.Delete;
import io.descoped.dc.api.node.Eval;
import io.descoped.dc.api.node.Execute;
import io.descoped.dc.api.node.Expression;
import io.descoped.dc.api.node.FlowContext;
import io.descoped.dc.api.node.ForEach;
import io.descoped.dc.api.node.FormEncoding;
import io.descoped.dc.api.node.Get;
import io.descoped.dc.api.node.HttpStatusRetryWhile;
import io.descoped.dc.api.node.HttpStatusValidation;
import io.descoped.dc.api.node.Identity;
import io.descoped.dc.api.node.JqPath;
import io.descoped.dc.api.node.JsonToken;
import io.descoped.dc.api.node.JwtIdentity;
import io.descoped.dc.api.node.JwtTokenBodyPublisherProducer;
import io.descoped.dc.api.node.NextPage;
import io.descoped.dc.api.node.Node;
import io.descoped.dc.api.node.NodeWithId;
import io.descoped.dc.api.node.Paginate;
import io.descoped.dc.api.node.Parallel;
import io.descoped.dc.api.node.Post;
import io.descoped.dc.api.node.Process;
import io.descoped.dc.api.node.Publish;
import io.descoped.dc.api.node.Put;
import io.descoped.dc.api.node.Query;
import io.descoped.dc.api.node.RegEx;
import io.descoped.dc.api.node.ResponsePredicate;
import io.descoped.dc.api.node.Security;
import io.descoped.dc.api.node.Sequence;
import io.descoped.dc.api.node.StringBodyPublisherProducer;
import io.descoped.dc.api.node.Template;
import io.descoped.dc.api.node.Validator;
import io.descoped.dc.api.node.Value;
import io.descoped.dc.api.node.WhenExpressionIsTrue;
import io.descoped.dc.api.node.WhenVariableIsNull;
import io.descoped.dc.api.node.XPath;
import io.descoped.dc.api.node.XmlToken;
import io.descoped.dc.api.security.Masking;
import io.descoped.dc.api.node.builder.JwtClaims;
import io.descoped.dc.api.node.builder.JwtHeaderClaims;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * A built {@link Specification} as canonical text, so two models can be compared without the JSON writer and without
 * the nodes' {@code equals} or {@code toString}. It reads the nodes' accessors only.
 * <p>
 * The text has one line per node and per property, indented two spaces per level. A node's line is its kind, the
 * simple name of its node type ({@code Get}, {@code Paginate}, {@code JqPath}, ...), and its properties follow
 * one level deeper, in a fixed order. A property with a value is {@code name value}; a property that holds nodes is
 * {@code name} with the nodes one level deeper, or {@code name null} and {@code name []} when it has none; a map is
 * {@code name} with one line per entry, {@code key value} or {@code key} with the node below it, in the map's own
 * order. Text is quoted with {@code "}, with {@code \}, {@code "}, line breaks, tabs and other control characters
 * escaped; whole numbers and booleans are bare, as are names of constants ({@code SECONDS}); a missing value is
 * {@code null}. Every property is printed, also when it is empty, so a property added later shows in a diff.
 * <p>
 * The specification's id, name and start function come first, then its configurations (the flow context and the
 * security), then its functions: the start function, then the functions it executes, in the order the dump meets
 * their {@code Execute}, each once, and then any function nothing reaches, the smallest id first, with the functions
 * it executes. An {@code Execute} prints the id of its target, never the target. The global state of the flow
 * context is printed sorted by key, so the text does not depend on the order the specification gives it in.
 */
public final class ModelDump {

    private static final String INDENT = "  ";
    // property names that several kinds have
    private static final String VARIABLES = "variables";
    private static final String SPLIT_QUERY = "splitQuery";
    private static final String PIPES = "pipes";
    private static final String QUERY = "query";
    private static final String EXPRESSION = "expression";
    private static final String BINDINGS = "bindings";
    private static final String IDENTIFIER = "identifier";
    private static final String BODY_PUBLISHER = "bodyPublisher";
    private static final String POSITION_VARIABLE_EXPRESSION = "positionVariableExpression";

    private final StringBuilder text = new StringBuilder();
    // the ids the Execute nodes of the function being dumped name, in the order they are met
    private final List<String> executed = new ArrayList<>();

    // null for the canonical text; else the values of secret names are masked
    private final Masking masking;

    private ModelDump(Masking masking) {
        this.masking = masking;
    }

    /**
     * The canonical text of a built specification.
     *
     * @param specification the specification, as {@link io.descoped.dc.api.node.builder.SpecificationBuilder#end()}
     *                      returns it
     * @return the text, each line ended by a line feed
     */
    public static String dump(Specification specification) {
        Objects.requireNonNull(specification, "specification");
        ModelDump dump = new ModelDump(null);
        dump.specification(specification);
        return dump.text.toString();
    }

    /**
     * The text of a built specification for a log: as {@link #dump(Specification)}, with the value masked of every
     * header, variable, global state key, content state key, claim and URL query parameter whose name is secret.
     * A secret written into another text (a URL's path, a body) is printed as written.
     *
     * @param specification the specification
     * @param masking       what decides, by its name, that a value is secret
     * @return the text, each line ended by a line feed
     */
    public static String dump(Specification specification, Masking masking) {
        Objects.requireNonNull(specification, "specification");
        ModelDump dump = new ModelDump(Objects.requireNonNull(masking, "masking"));
        dump.specification(specification);
        return dump.text.toString();
    }

    private void specification(Specification specification) {
        line(0, "Specification");
        property(1, "id", specification.id());
        property(1, "name", specification.name());
        String startFunctionId = specification.startFunction() instanceof NodeWithId start ? start.id() : null;
        property(1, "startFunction", startFunctionId);
        node(1, "flowContext", specification.flowContext());
        node(1, "security", specification.security());
        functions(specification.functions(), startFunctionId);
    }

    private void functions(Map<String, ?> nodeById, String startFunctionId) {
        Map<String, NodeWithId> functionById = functionsOf(nodeById);
        if (functionById.isEmpty()) {
            line(1, "functions []");
            return;
        }
        line(1, "functions");
        List<String> order = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (startFunctionId != null && functionById.containsKey(startFunctionId)) {
            order.add(startFunctionId);
            seen.add(startFunctionId);
        }
        TreeSet<String> unreached = new TreeSet<>(functionById.keySet());
        int next = 0;
        while (next < order.size() || addFirstUnreached(order, seen, unreached)) {
            String id = order.get(next++);
            executed.clear();
            node(2, functionById.get(id));
            for (String target : executed) {
                if (functionById.containsKey(target) && seen.add(target)) {
                    order.add(target);
                }
            }
        }
    }

    // only the nodes with an id are functions
    private static Map<String, NodeWithId> functionsOf(Map<String, ?> nodeById) {
        Map<String, NodeWithId> functionById = new LinkedHashMap<>();
        if (nodeById != null) {
            for (Map.Entry<String, ?> entry : nodeById.entrySet()) {
                if (entry.getValue() instanceof NodeWithId function) {
                    functionById.put(entry.getKey(), function);
                }
            }
        }
        return functionById;
    }

    // adds the smallest id that nothing has reached to the order; false when every function is in the order
    private static boolean addFirstUnreached(List<String> order, Set<String> seen, TreeSet<String> unreached) {
        unreached.removeAll(seen);
        if (unreached.isEmpty()) {
            return false;
        }
        String first = unreached.first();
        order.add(first);
        seen.add(first);
        return true;
    }

    private void node(int depth, Base node) {
        switch (node) {
            case null -> line(depth, "null");
            case Node flowNode -> flowNode(depth, flowNode);
            case FlowContext flowContext -> flowContext(depth, flowContext);
            case Security(String sslBundleName, List<Identity> identities) -> {
                line(depth, "Security");
                property(depth + 1, "bundleName", sslBundleName);
                nodes(depth + 1, "identities", identities);
            }
            case JwtIdentity identity -> jwtIdentity(depth, identity);
            // the kinds that are parts of a function or a step: conditions, validators, bodies and queries
            case WhenVariableIsNull(String identifier) -> {
                line(depth, "WhenVariableIsNull");
                property(depth + 1, IDENTIFIER, identifier);
            }
            case WhenExpressionIsTrue(Expression expression) -> {
                line(depth, "WhenExpressionIsTrue");
                // the dump keeps the JSON form's name of the property
                property(depth + 1, IDENTIFIER, text(expression));
            }
            case HttpStatusValidation validation -> httpStatusValidation(depth, validation);
            case HttpStatusRetryWhile(Integer statusCode, TimeUnit duration, Integer amount) -> {
                line(depth, "HttpStatusRetryWhile");
                property(depth + 1, "statusCode", statusCode);
                property(depth + 1, "duration", duration);
                property(depth + 1, "amount", amount);
            }
            case BodyContains(Query query, String equalToStringLiteral) -> {
                line(depth, "BodyContains");
                node(depth + 1, QUERY, query);
                property(depth + 1, "equalToStringLiteral", equalToStringLiteral);
            }
            case BodyPublisher(FormEncoding encoding, BodyPublisherProducer plainText,
                               BodyPublisherProducer urlEncodedData, List<BodyPart> parts) -> {
                line(depth, "BodyPublisher");
                property(depth + 1, "encoding", encoding);
                node(depth + 1, "plainTextData", plainText);
                node(depth + 1, "urlEncodedData", urlEncodedData);
                bodyParts(depth + 1, parts);
            }
            case StringBodyPublisherProducer(Template data) -> {
                line(depth, "StringBodyPublisherProducer");
                property(depth + 1, "data", text(data));
            }
            case JwtTokenBodyPublisherProducer(Identity identity, String bindTo, Template token) -> {
                line(depth, "JwtTokenBodyPublisherProducer");
                property(depth + 1, "identityId", identity == null ? null : identity.id());
                property(depth + 1, "bindTo", bindTo);
                property(depth + 1, "token", text(token));
            }
            case Body _ -> line(depth, "Body");
            case Eval(Query query, String bind, Expression expression) -> {
                line(depth, "Eval");
                node(depth + 1, QUERY, query);
                property(depth + 1, "bindToVariable", bind);
                property(depth + 1, EXPRESSION, text(expression));
            }
            case XPath(String expression, Map<String, String> bindings) -> {
                line(depth, "XPath");
                property(depth + 1, EXPRESSION, expression);
                values(depth + 1, BINDINGS, bindings);
            }
            case JqPath(String expression, Map<String, String> bindings) -> {
                line(depth, "JqPath");
                property(depth + 1, EXPRESSION, expression);
                values(depth + 1, BINDINGS, bindings);
            }
            case RegEx(Query query, String expression) -> {
                line(depth, "RegEx");
                node(depth + 1, QUERY, query);
                property(depth + 1, EXPRESSION, expression);
            }
            case JsonToken _ -> line(depth, "JsonToken");
            case XmlToken _ -> line(depth, "XmlToken");
        }
    }

    private void flowNode(int depth, Node node) {
        switch (node) {
            case Paginate(String id, Map<String, String> variables, List<Execute> targets, int threshold,
                          Condition condition, boolean addPageContent, String positionVariable) -> {
                line(depth, "Paginate");
                property(depth + 1, "id", id);
                values(depth + 1, VARIABLES, variables);
                nodes(depth + 1, "iterate", targets);
                property(depth + 1, "threshold", threshold);
                node(depth + 1, "until", condition);
                property(depth + 1, "addPageContent", addPageContent);
                property(depth + 1, "positionVariable", positionVariable);
            }
            case Get(String id, Template url, Map<String, List<String>> headers, List<HttpStatusRetryWhile> retryWhile,
                     List<Validator> responseValidators, List<Node> steps, List<String> returnVariables) -> {
                operation(depth, "Get", id, url, headers);
                nodes(depth + 1, "retryWhile", retryWhile);
                operationResult(depth, responseValidators, steps, returnVariables);
            }
            case Post(String id, Template url, Map<String, List<String>> headers, BodyPublisher bodyPublisher,
                      List<Validator> responseValidators, List<Node> steps, List<String> returnVariables) -> {
                operation(depth, "Post", id, url, headers);
                node(depth + 1, BODY_PUBLISHER, bodyPublisher);
                operationResult(depth, responseValidators, steps, returnVariables);
            }
            case Put(String id, Template url, Map<String, List<String>> headers, BodyPublisher bodyPublisher,
                     List<Validator> responseValidators, List<Node> steps, List<String> returnVariables) -> {
                operation(depth, "Put", id, url, headers);
                node(depth + 1, BODY_PUBLISHER, bodyPublisher);
                operationResult(depth, responseValidators, steps, returnVariables);
            }
            case Delete(String id, Template url, Map<String, List<String>> headers, List<Validator> responseValidators,
                        List<Node> steps, List<String> returnVariables) -> {
                operation(depth, "Delete", id, url, headers);
                operationResult(depth, responseValidators, steps, returnVariables);
            }
            case Execute(String executeId, List<String> requiredInputs, Map<String, Query> inputVariables) -> {
                line(depth, "Execute");
                property(depth + 1, "executeId", executeId);
                property(depth + 1, "requiredInputs", requiredInputs);
                nodeMap(depth + 1, "inputVariables", inputVariables);
                executed.add(executeId);
            }
            case Sequence(Query splitToListQuery, Query expectedQuery) -> {
                line(depth, "Sequence");
                node(depth + 1, SPLIT_QUERY, splitToListQuery);
                node(depth + 1, "expectedQuery", expectedQuery);
            }
            case NextPage(Map<String, Query> outputs) -> {
                line(depth, "NextPage");
                nodeMap(depth + 1, "outputs", outputs);
            }
            case Parallel(Query splitQuery, Map<String, Query> variables, List<Node> steps) -> {
                line(depth, "Parallel");
                node(depth + 1, SPLIT_QUERY, splitQuery);
                nodeMap(depth + 1, VARIABLES, variables);
                nodes(depth + 1, PIPES, steps);
            }
            case ForEach(Query splitToListQuery, List<Node> steps) -> {
                line(depth, "ForEach");
                node(depth + 1, SPLIT_QUERY, splitToListQuery);
                nodes(depth + 1, PIPES, steps);
            }
            case Process(String processor, Set<String> requiredOutputs) -> {
                line(depth, "Process");
                property(depth + 1, "processor", processor);
                property(depth + 1, "requiredOutputs", requiredOutputs);
            }
            case Console _ -> line(depth, "Console");
            case AddContent(Expression positionVariableExpression, Template contentKey, Map<String, Object> state) -> {
                line(depth, "AddContent");
                property(depth + 1, POSITION_VARIABLE_EXPRESSION, text(positionVariableExpression));
                property(depth + 1, "contentKey", text(contentKey));
                values(depth + 1, "state", state);
            }
            case Publish(Expression positionVariableExpression) -> {
                line(depth, "Publish");
                property(depth + 1, POSITION_VARIABLE_EXPRESSION, text(positionVariableExpression));
            }
        }
    }

    // the parts of a multipart body, which are not nodes
    private void bodyParts(int depth, List<BodyPart> parts) {
        if (parts == null) {
            property(depth, "partsData", null);
        } else if (parts.isEmpty()) {
            line(depth, "partsData []");
        } else {
            line(depth, "partsData");
            for (BodyPart part : parts) {
                bodyPart(depth + 1, part);
            }
        }
    }

    private void bodyPart(int depth, BodyPart part) {
        if (part == null) {
            line(depth, "null");
            return;
        }
        line(depth, "BodyPart");
        property(depth + 1, "name", part.name());
        property(depth + 1, "filename", part.filename());
        property(depth + 1, "value", part.value());
        property(depth + 1, "charset", part.charset());
    }

    private void flowContext(int depth, FlowContext flowContext) {
        line(depth, "FlowContext");
        values(depth + 1, "headers", flowContext.headers());
        values(depth + 1, VARIABLES, flowContext.variables());
        values(depth + 1, "globalState", sortedByKey(flowContext.globalState()));
    }

    // the global state is printed sorted by key, so the dump does not depend on the order it was given in
    private static Map<Object, Object> sortedByKey(Map<Object, Object> globalState) {
        return globalState.entrySet().stream()
                .sorted(Comparator.comparing(entry -> String.valueOf(entry.getKey())))
                .collect(LinkedHashMap::new, (sorted, entry) -> sorted.put(entry.getKey(), entry.getValue()), Map::putAll);
    }

    private void jwtIdentity(int depth, JwtIdentity identity) {
        line(depth, "JwtIdentity");
        property(depth + 1, "id", identity.id());
        JwtHeaderClaims headerClaims = identity.headerClaims();
        if (headerClaims == null) {
            property(depth + 1, "headerClaims", null);
        } else {
            line(depth + 1, "headerClaims");
            property(depth + 2, "alg", headerClaims.alg());
            property(depth + 2, "sslBundleName", headerClaims.sslBundleName());
        }
        JwtClaims claims = identity.claims();
        values(depth + 1, "claims", claims == null ? null : claims.claims());
    }

    private void operation(int depth, String kind, String id, Template url, Map<String, List<String>> headers) {
        line(depth, kind);
        property(depth + 1, "id", id);
        property(depth + 1, "url", url(text(url)));
        values(depth + 1, "requestHeaders", headers);
    }

    // the URL as written, or for a log: with the value masked of every query parameter whose name is secret
    private String url(String url) {
        int query = url == null ? -1 : url.indexOf('?');
        if (masking == null || query < 0) {
            return url;
        }
        return url.substring(0, query + 1) + Arrays.stream(url.substring(query + 1).split("&", -1))
                .map(this::parameter)
                .collect(Collectors.joining("&"));
    }

    private String parameter(String parameter) {
        int equals = parameter.indexOf('=');
        return equals >= 0 && masking.isSecret(parameter.substring(0, equals))
                ? parameter.substring(0, equals + 1) + Masking.MASK
                : parameter;
    }

    private void operationResult(int depth, List<Validator> validators, List<Node> pipes, List<String> returnVariables) {
        nodes(depth + 1, "responseValidators", validators);
        nodes(depth + 1, PIPES, pipes);
        property(depth + 1, "returnVariables", returnVariables);
    }

    private void httpStatusValidation(int depth, HttpStatusValidation validation) {
        line(depth, "HttpStatusValidation");
        Map<HttpStatus, List<ResponsePredicate>> success = validation.success();
        if (success == null) {
            property(depth + 1, "success", null);
        } else if (success.isEmpty()) {
            line(depth + 1, "success {}");
        } else {
            line(depth + 1, "success");
            for (Map.Entry<HttpStatus, List<ResponsePredicate>> entry : success.entrySet()) {
                nodes(depth + 2, code(entry.getKey()), entry.getValue());
            }
        }
        List<HttpStatus> failed = validation.failed();
        line(depth + 1, "failed " + (failed == null ? "null"
                : failed.stream().map(ModelDump::code).collect(Collectors.joining(", ", "[", "]"))));
    }

    // a template or an expression is printed as its text
    private static String text(Value value) {
        return value == null ? null : value.text();
    }

    private static String code(HttpStatus status) {
        return status == null ? "null" : Integer.toString(status.code());
    }

    // a property that holds one node
    private void node(int depth, String name, Base node) {
        if (node == null) {
            property(depth, name, null);
        } else {
            line(depth, name);
            node(depth + 1, node);
        }
    }

    // a property that holds a list of nodes
    private void nodes(int depth, String name, Collection<? extends Base> nodes) {
        if (nodes == null) {
            property(depth, name, null);
        } else if (nodes.isEmpty()) {
            line(depth, name + " []");
        } else {
            line(depth, name);
            for (Base node : nodes) {
                node(depth + 1, node);
            }
        }
    }

    // a property that maps names to nodes
    private void nodeMap(int depth, String name, Map<String, ? extends Base> nodeByName) {
        if (nodeByName == null) {
            property(depth, name, null);
        } else if (nodeByName.isEmpty()) {
            line(depth, name + " {}");
        } else {
            line(depth, name);
            for (Map.Entry<String, ? extends Base> entry : nodeByName.entrySet()) {
                node(depth + 1, value(entry.getKey()), entry.getValue());
            }
        }
    }

    // a property that maps keys to values
    private void values(int depth, String name, Map<?, ?> valueByKey) {
        if (valueByKey == null) {
            property(depth, name, null);
        } else if (valueByKey.isEmpty()) {
            line(depth, name + " {}");
        } else {
            line(depth, name);
            for (Map.Entry<?, ?> entry : valueByKey.entrySet()) {
                boolean secret = masking != null && entry.getKey() instanceof String key && masking.isSecret(key);
                line(depth + 1, value(entry.getKey()) + " " + value(secret ? Masking.MASK : entry.getValue()));
            }
        }
    }

    private void property(int depth, String name, Object value) {
        line(depth, name + " " + value(value));
    }

    private void line(int depth, String content) {
        text.append(INDENT.repeat(depth)).append(content).append('\n');
    }

    private static String value(Object value) {
        return switch (value) {
            case null -> "null";
            case String string -> quote(string);
            case Integer number -> number.toString();
            case Boolean bool -> bool.toString();
            case Enum<?> constant -> constant.name();
            case Charset charset -> quote(charset.name());
            case byte[] bytes -> "bytes " + quote(Base64.getEncoder().encodeToString(bytes));
            case Collection<?> values -> values.stream().map(ModelDump::value).collect(Collectors.joining(", ", "[", "]"));
            // a value of another type, which only a specification built in Java can hold: its type and its text
            default -> value.getClass().getSimpleName() + " " + quote(String.valueOf(value));
        };
    }

    private static String quote(String text) {
        StringBuilder quoted = new StringBuilder(text.length() + 2).append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '\\' -> quoted.append("\\\\");
                case '"' -> quoted.append("\\\"");
                case '\n' -> quoted.append("\\n");
                case '\r' -> quoted.append("\\r");
                case '\t' -> quoted.append("\\t");
                default -> {
                    if (c < 0x20) {
                        quoted.append(String.format("\\u%04x", (int) c));
                    } else {
                        quoted.append(c);
                    }
                }
            }
        }
        return quoted.append('"').toString();
    }
}
