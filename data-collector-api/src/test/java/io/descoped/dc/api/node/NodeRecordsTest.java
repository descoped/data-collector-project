package io.descoped.dc.api.node;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.http.HttpStatus;
import io.descoped.dc.api.node.builder.AddContentBuilder;
import io.descoped.dc.api.node.builder.BodyPublisherBuilder;
import io.descoped.dc.api.node.builder.BuildContext;
import io.descoped.dc.api.node.builder.ExecuteBuilder;
import io.descoped.dc.api.node.builder.GetBuilder;
import io.descoped.dc.api.node.builder.HttpStatusValidationBuilder;
import io.descoped.dc.api.node.builder.JwtClaims;
import io.descoped.dc.api.node.builder.JwtHeaderClaims;
import io.descoped.dc.api.node.builder.LeafNodeBuilder;
import io.descoped.dc.api.node.builder.NextPageBuilder;
import io.descoped.dc.api.node.builder.NodeBuilder;
import io.descoped.dc.api.node.builder.PaginateBuilder;
import io.descoped.dc.api.node.builder.ParallelBuilder;
import io.descoped.dc.api.node.builder.ProcessBuilder;
import io.descoped.dc.api.node.builder.SecurityBuilder;
import io.descoped.dc.api.node.builder.SpecificationContextBuilder;
import io.descoped.dc.api.node.builder.StringBodyPublisherProducerBuilder;
import io.descoped.dc.api.node.builder.XmlTokenBuilder;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static io.descoped.dc.api.Builders.addContent;
import static io.descoped.dc.api.Builders.body;
import static io.descoped.dc.api.Builders.bodyContains;
import static io.descoped.dc.api.Builders.bodyPublisher;
import static io.descoped.dc.api.Builders.claims;
import static io.descoped.dc.api.Builders.console;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.delete;
import static io.descoped.dc.api.Builders.eval;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.forEach;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.headerClaims;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.jsonToken;
import static io.descoped.dc.api.Builders.jwt;
import static io.descoped.dc.api.Builders.jwtToken;
import static io.descoped.dc.api.Builders.nextPage;
import static io.descoped.dc.api.Builders.paginate;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.post;
import static io.descoped.dc.api.Builders.process;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.put;
import static io.descoped.dc.api.Builders.regex;
import static io.descoped.dc.api.Builders.security;
import static io.descoped.dc.api.Builders.sequence;
import static io.descoped.dc.api.Builders.status;
import static io.descoped.dc.api.Builders.statusCode;
import static io.descoped.dc.api.Builders.whenExpressionIsTrue;
import static io.descoped.dc.api.Builders.whenVariableIsNull;
import static io.descoped.dc.api.Builders.xpath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// every kind is a record: built from builders with the same settings they are equal, they hold unmodifiable copies
// of their collections, and building does not change the builder
class NodeRecordsTest {

    private static final String URL = "http://localhost/api";
    // the function an Execute of the flow kinds names
    private static final String TARGET = "target";

    private static final Security SECURITY = security()
            .identity(jwt("identity", headerClaims().alg("RS256").x509CertChain("bundle"), claims().issuer("${clientId}")))
            .build();

    // a kind, and a builder of it made afresh on each call
    record Kind(String name, Supplier<?> builder) {
    }

    static List<Kind> kinds() {
        return List.of(
                new Kind("JqPath", () -> jqpath(".a == $b").bind("b")),
                new Kind("XPath", () -> xpath("/a[@b = $b]").bind("b", "c")),
                new Kind("RegEx", () -> regex(xpath("/a"), "[0-9]+")),
                new Kind("Eval", () -> eval(jqpath(".a"), "a", "${a + 1}")),
                new Kind("Eval", () -> eval("${1}")),
                new Kind("Body", () -> body()),
                new Kind("JsonToken", () -> jsonToken()),
                new Kind("XmlToken", XmlTokenBuilder::new),
                new Kind("WhenVariableIsNull", () -> whenVariableIsNull("next")),
                new Kind("WhenExpressionIsTrue", () -> whenExpressionIsTrue("${done}")),
                new Kind("HttpStatusValidation", () -> status().success(200).success(404, bodyContains(jqpath(".kode"), "SP-002")).fail(500)),
                new Kind("BodyContains", () -> bodyContains(jqpath(".kode"), "SP-002")),
                new Kind("HttpStatusRetryWhile", () -> statusCode().is(429, TimeUnit.SECONDS, 1)),
                new Kind("BodyPublisher", () -> bodyPublisher().plainText("${text}").textPart("a", "b").formPart("c", "file", "d")),
                new Kind("StringBodyPublisherProducer", () -> new StringBodyPublisherProducerBuilder("a=${b}")),
                new Kind("JwtTokenBodyPublisherProducer", () -> jwtToken().identityId("identity").bindTo("JWT").token("assertion=${JWT}")),
                new Kind("JwtIdentity", () -> jwt("identity", headerClaims().alg("RS256"), claims().issuer("issuer").claim("scope", "read"))),
                new Kind("Security", () -> security().sslBundleName("bundle").identity(jwt("identity", headerClaims(), claims()))),
                new Kind("FlowContext", () -> context().topic("topic").header("accept", "application/json").variable("v", "${x}"))
        );
    }

    // a leaf builder is built with the security, so a JWT token producer finds its identity
    static Object build(Object builder) {
        return switch (builder) {
            case LeafNodeBuilder leaf -> leaf.build(BuildContext.of(SECURITY));
            case NodeBuilder node -> node.build();
            default -> throw new IllegalArgumentException(builder.getClass().getName());
        };
    }

    @Test
    void thatEqualBuildersBuildEqualRecordsOfTheKind() {
        for (Kind kind : kinds()) {
            Object built = build(kind.builder().get());
            Object other = build(kind.builder().get());
            assertTrue(built.getClass().isRecord(), kind.name());
            assertEquals(kind.name(), built.getClass().getSimpleName());
            assertEquals(kind.name(), ((Base) built).kind());
            assertEquals(built, other, kind.name());
            assertEquals(built.hashCode(), other.hashCode(), kind.name());
        }
    }

    @Test
    void thatALeafRecordComparesEveryProperty() {
        assertNotEquals(build(jwt("identity", headerClaims().alg("RS256"), claims().issuer("issuer"))),
                build(jwt("other", headerClaims().alg("RS256"), claims().issuer("issuer"))));
        assertNotEquals(build(jwt("identity", headerClaims().alg("RS256"), claims().issuer("issuer"))),
                build(jwt("identity", headerClaims().alg("RS256"), claims().issuer("other"))));
        assertNotEquals(build(new StringBodyPublisherProducerBuilder("a")), build(new StringBodyPublisherProducerBuilder("b")));
        // two kinds with the same properties are not equal
        assertNotEquals(build(xpath("/a")), build(jqpath("/a")));
    }

    // a builder is a tool that holds settings while a specification is put together: it compares by identity
    @Test
    void thatABuilderComparesByIdentity() {
        GetBuilder builder = get("get").url(URL);
        Object same = builder;
        assertEquals(same, builder);
        assertNotEquals(get("get").url(URL), builder);
        assertEquals(buildFlow(get("get").url(URL)), buildFlow(builder));
    }

    @Test
    // a build that changed its builder the same way every time would pass here; the default validator of an
    // operation, the one such default, has its own test below
    void thatBuildingTwiceGivesEqualRecordsAndWhatAFreshBuilderGives() {
        for (Kind kind : kinds()) {
            Object builder = kind.builder().get();
            Object first = build(builder);
            Object second = build(builder);
            assertEquals(first, second, kind.name());
            assertEquals(build(kind.builder().get()), second, kind.name());
        }
    }

    @Test
    void thatTheCollectionsOfARecordCannotBeChanged() {
        HttpStatusValidation validation = status().success(200).success(404, bodyContains(jqpath(".kode"), "SP-002")).fail(500).build();
        Map<HttpStatus, List<ResponsePredicate>> success = validation.success();
        List<ResponsePredicate> predicates = success.get(HttpStatus.HTTP_OK);
        List<HttpStatus> failed = validation.failed();
        List<ResponsePredicate> none = List.of();
        assertThrows(UnsupportedOperationException.class, () -> success.put(HttpStatus.HTTP_CREATED, none));
        assertThrows(UnsupportedOperationException.class, () -> predicates.add(null));
        assertThrows(UnsupportedOperationException.class, () -> failed.add(HttpStatus.HTTP_CREATED));

        List<BodyPart> parts = bodyPublisher().textPart("a", "b").<BodyPublisher>build().parts();
        assertThrows(UnsupportedOperationException.class, () -> parts.add(null));

        List<Identity> identities = SECURITY.identities();
        assertThrows(UnsupportedOperationException.class, () -> identities.add(null));

        FlowContext flowContext = context().header("accept", "application/json").variable("v", "x").globalState("k", "v").build();
        Map<String, List<String>> headers = flowContext.headers();
        List<String> accept = headers.get("accept");
        Map<String, Object> variables = flowContext.variables();
        Map<Object, Object> globalState = flowContext.globalState();
        List<String> values = List.of();
        assertThrows(UnsupportedOperationException.class, () -> headers.put("h", values));
        assertThrows(UnsupportedOperationException.class, () -> accept.add("text/plain"));
        assertThrows(UnsupportedOperationException.class, () -> variables.put("w", "y"));
        assertThrows(UnsupportedOperationException.class, () -> globalState.put("l", "w"));

        Map<String, String> claims = claims().issuer("issuer").claims();
        Map<String, String> headerClaims = headerClaims().alg("RS256").headerClaims();
        assertThrows(UnsupportedOperationException.class, () -> claims.put("scope", "read"));
        assertThrows(UnsupportedOperationException.class, () -> headerClaims.put("alg", "none"));

        Map<String, String> jqBindings = jqpath(".a == $b").bind("b").<JqPath>build().bindings();
        Map<String, String> xpathBindings = xpath("/a[@b = $b]").bind("b").<XPath>build().bindings();
        assertThrows(UnsupportedOperationException.class, () -> jqBindings.put("c", "c"));
        assertThrows(UnsupportedOperationException.class, () -> xpathBindings.put("c", "c"));
    }

    // a query's bindings keep the order they are given in, a query without any has none, and a later binding of a
    // name replaces the first
    @Test
    void thatAQueryKeepsItsBindingsInOrder() {
        JqPath jq = jqpath("[$z, $a]").bind("z").bind("a", "first").bind("z", "last").build();
        assertEquals(List.of("z", "a"), List.copyOf(jq.bindings().keySet()));
        assertEquals(List.of("last", "first"), List.copyOf(jq.bindings().values()));
        assertEquals(Map.of(), jqpath(".a").<JqPath>build().bindings());
        assertEquals(Map.of(), new XPath("/a", null).bindings());
    }

    @Test
    void thatARecordDoesNotChangeWhenItsBuilderChanges() {
        BodyPublisherBuilder bodyPublisherBuilder = bodyPublisher().textPart("a", "b");
        BodyPublisher bodyPublisher = bodyPublisherBuilder.build();
        bodyPublisherBuilder.textPart("c", "d");
        assertEquals(List.of(new BodyPart("a", "b", StandardCharsets.UTF_8)), bodyPublisher.parts());

        HttpStatusValidationBuilder statusBuilder = status().success(200);
        HttpStatusValidation validation = statusBuilder.build();
        statusBuilder.success(201).fail(500);
        assertEquals(List.of(HttpStatus.HTTP_OK), List.copyOf(validation.success().keySet()));
        assertEquals(List.of(), validation.failed());

        SecurityBuilder securityBuilder = security().identity(jwt("identity", headerClaims(), claims()));
        Security security = securityBuilder.build();
        securityBuilder.identity(jwt("other", headerClaims(), claims()));
        assertEquals(1, security.identities().size());

        SpecificationContextBuilder contextBuilder = context().variable("a", "1");
        FlowContext flowContext = contextBuilder.build();
        contextBuilder.variable("b", "2").header("h", "v").globalState("k", "v");
        assertEquals(Map.of("a", "1"), flowContext.variables());
        assertTrue(flowContext.headers().isEmpty());
        assertTrue(flowContext.globalState().isEmpty());

        JwtClaims claims = claims().issuer("issuer");
        JwtClaims withAudience = claims.audience("audience");
        assertNull(claims.audience());
        assertEquals("audience", withAudience.audience());
        JwtHeaderClaims headerClaims = headerClaims().alg("RS256");
        JwtHeaderClaims withBundle = headerClaims.x509CertChain("bundle");
        assertNull(headerClaims.sslBundleName());
        assertEquals("bundle", withBundle.sslBundleName());
    }

    @Test
    void thatANullValueSurvives() {
        FlowContext flowContext = context().variable("first", "1").variable("nothing", null).variable("last", "2")
                .globalState("key", null).build();
        assertEquals(List.of("first", "nothing", "last"), List.copyOf(flowContext.variables().keySet()));
        assertTrue(flowContext.variables().containsKey("nothing"));
        assertNull(flowContext.variables().get("nothing"));
        assertTrue(flowContext.globalState().containsKey("key"));
        assertNull(flowContext.globalState().get("key"));

        JwtClaims claims = claims().claim("nothing", null);
        assertTrue(claims.claims().containsKey("nothing"));
        assertNull(claims.claims().get("nothing"));
    }

    @Test
    void thatTextThatIsEvaluatedIsATemplateOrAnExpression() {
        assertEquals(new Expression("${a + 1}"), eval(jqpath(".a"), "a", "${a + 1}").<Eval>build().expression());
        assertEquals(new Expression("${done}"), whenExpressionIsTrue("${done}").<WhenExpressionIsTrue>build().expression());
        assertEquals(new Template("a=${b}"), new StringBodyPublisherProducerBuilder("a=${b}").<StringBodyPublisherProducer>build().text());
        JwtTokenBodyPublisherProducer producer = jwtToken().identityId("identity").bindTo("JWT").token("assertion=${JWT}")
                .build(BuildContext.of(SECURITY));
        assertEquals(new Template("assertion=${JWT}"), producer.token());
        // a text that is not given stays absent
        assertNull(new StringBodyPublisherProducerBuilder(null).<StringBodyPublisherProducer>build().text());
    }

    // the flow kinds, each with a builder made afresh on each call
    static List<FlowKind> flowKinds() {
        return List.of(
                new FlowKind("Get", () -> get("get").url(URL + "${page}").header("Accept", "application/json").header("Accept", "text/plain")
                        .retryWhile(statusCode().is(429, TimeUnit.SECONDS, 1)).validate(status().success(200)).pipe(console())
                        .returnVariables("next")),
                // without a validator: the build gives the default one
                new FlowKind("Get", () -> get("default").url(URL)),
                new FlowKind("Post", () -> post("post").url(URL).header("Accept", "application/json")
                        .data(bodyPublisher().plainText("${text}")).pipe(console()).returnVariables("next")),
                new FlowKind("Put", () -> put("put").url(URL).header("Accept", "application/json")
                        .data(bodyPublisher().plainText("${text}")).validate(status().success(201))),
                new FlowKind("Delete", () -> delete("delete").url(URL).header("Accept", "application/json").pipe(console())),
                new FlowKind("Paginate", () -> paginate("loop").variable("from", "${next}").variable("size", "10")
                        .iterate(execute(TARGET)).prefetchThreshold(5).until(whenVariableIsNull("next")).addPageContent("from")),
                new FlowKind("Sequence", () -> sequence(xpath("/feed/entry")).expected(xpath("/entry/id"))),
                new FlowKind("NextPage", () -> nextPage().output("next", xpath("/feed/next")).output("count", jqpath(".count"))),
                new FlowKind("Parallel", () -> parallel(xpath("/feed/entry")).variable("position", xpath("/entry/id"))
                        .pipe(addContent("${position}", "entry")).pipe(publish("${position}"))),
                new FlowKind("ForEach", () -> forEach(jqpath(".items[]")).pipe(console())),
                new FlowKind("Execute", () -> execute(TARGET).inputVariable("b", jqpath(".b")).requiredInput("b").inputVariable("a", jqpath(".a"))),
                new FlowKind("Process", () -> process("processor").output("x").output("y")),
                new FlowKind("AddContent", () -> addContent("${position}", "entry-${kind}").storeState("key", "${value}").storeState("count", 1)),
                new FlowKind("Publish", () -> publish("${position}")),
                new FlowKind("Console", () -> console())
        );
    }

    // a flow kind, and a builder of it made afresh on each call
    record FlowKind(String name, Supplier<NodeBuilder> builder) {
    }

    // a flow node is built as a specification builds it: a step of a function, beside the function an Execute names
    static Node buildFlow(NodeBuilder builder) {
        Specification specification = Specification.start("records", "records", "holder")
                .function(get(TARGET).url(URL))
                .function(get("holder").url(URL).pipe(builder))
                .end();
        return ((Get) specification.functions().get("holder")).steps().getFirst();
    }

    static <N extends Node> N buildFlow(NodeBuilder builder, Class<N> kind) {
        return kind.cast(buildFlow(builder));
    }

    @Test
    void thatEqualBuildersBuildEqualFlowRecordsOfTheKind() {
        for (FlowKind kind : flowKinds()) {
            Node built = buildFlow(kind.builder().get());
            Node other = buildFlow(kind.builder().get());
            assertTrue(built.getClass().isRecord(), kind.name());
            assertEquals(kind.name(), built.getClass().getSimpleName());
            assertEquals(kind.name(), built.kind());
            assertEquals(built, other, kind.name());
            assertEquals(built.hashCode(), other.hashCode(), kind.name());
        }
    }

    @Test
    void thatAFlowRecordComparesEveryProperty() {
        // the id and the retry rules count, which the node classes before the records left out
        assertNotEquals(buildFlow(get("a").url(URL)), buildFlow(get("b").url(URL)));
        assertNotEquals(buildFlow(get("a").url(URL)), buildFlow(get("a").url(URL + "/other")));
        assertNotEquals(buildFlow(get("a").url(URL)), buildFlow(post("a").url(URL)));
        assertNotEquals(buildFlow(get("a").url(URL)), buildFlow(get("a").url(URL).retryWhile(statusCode().is(429, TimeUnit.SECONDS, 1))));
        assertNotEquals(buildFlow(execute(TARGET).requiredInput("a")), buildFlow(execute(TARGET).requiredInput("b")));
    }

    @Test
    void thatBuildingAFlowNodeTwiceGivesEqualRecordsAndLeavesTheBuilderAsItWas() {
        for (FlowKind kind : flowKinds()) {
            NodeBuilder builder = kind.builder().get();
            Node first = buildFlow(builder);
            Node second = buildFlow(builder);
            assertEquals(first, second, kind.name());
            assertEquals(buildFlow(kind.builder().get()), second, kind.name());
        }
    }

    @Test
    void thatAnOperationWithoutAValidatorGetsTheDefaultOneAndTheBuilderNone() {
        GetBuilder builder = get("default").url(URL);
        Get node = buildFlow(builder, Get.class);
        assertEquals(List.of(status().success(200).build()), node.responseValidators());
        // the default is not added to the builder: a validator added after the build is the only one
        builder.validate(status().success(204));
        assertEquals(List.of(status().success(204).build()), buildFlow(builder, Get.class).responseValidators());
    }

    @Test
    void thatTheCollectionsOfAFlowRecordCannotBeChanged() {
        List<String> values = List.of();
        Node step = new Console();
        Query query = new Body();

        Get get = buildFlow(flowKinds().getFirst().builder().get(), Get.class);
        Map<String, List<String>> headers = get.headers();
        List<String> accept = headers.get("Accept");
        List<HttpStatusRetryWhile> retryWhile = get.retryWhile();
        List<Validator> validators = get.responseValidators();
        List<Node> steps = get.steps();
        List<String> returnVariables = get.returnVariables();
        assertThrows(UnsupportedOperationException.class, () -> headers.put("h", values));
        assertThrows(UnsupportedOperationException.class, () -> accept.add("text/html"));
        assertThrows(UnsupportedOperationException.class, () -> retryWhile.add(null));
        assertThrows(UnsupportedOperationException.class, () -> validators.add(null));
        assertThrows(UnsupportedOperationException.class, () -> steps.add(step));
        assertThrows(UnsupportedOperationException.class, () -> returnVariables.add("other"));

        Map<String, List<String>> postHeaders = buildFlow(post("post").url(URL).header("h", "v"), Post.class).headers();
        Map<String, List<String>> putHeaders = buildFlow(put("put").url(URL).header("h", "v"), Put.class).headers();
        Map<String, List<String>> deleteHeaders = buildFlow(delete("delete").url(URL).header("h", "v"), Delete.class).headers();
        assertThrows(UnsupportedOperationException.class, () -> postHeaders.put("other", values));
        assertThrows(UnsupportedOperationException.class, () -> putHeaders.put("other", values));
        assertThrows(UnsupportedOperationException.class, () -> deleteHeaders.put("other", values));

        Paginate paginate = buildFlow(paginate("loop").variable("from", "1").iterate(execute(TARGET)).until(whenVariableIsNull("next")), Paginate.class);
        Map<String, String> paginateVariables = paginate.variables();
        List<Execute> targets = paginate.targets();
        assertThrows(UnsupportedOperationException.class, () -> paginateVariables.put("to", "2"));
        assertThrows(UnsupportedOperationException.class, () -> targets.add(null));

        Map<String, Query> outputs = buildFlow(nextPage().output("next", xpath("/a")), NextPage.class).outputs();
        assertThrows(UnsupportedOperationException.class, () -> outputs.put("other", query));

        Parallel parallel = buildFlow(parallel(xpath("/a")).variable("position", xpath("/a/id")).pipe(console()), Parallel.class);
        Map<String, Query> parallelVariables = parallel.variables();
        List<Node> parallelSteps = parallel.steps();
        assertThrows(UnsupportedOperationException.class, () -> parallelVariables.put("other", query));
        assertThrows(UnsupportedOperationException.class, () -> parallelSteps.add(step));

        List<Node> forEachSteps = buildFlow(forEach(jqpath(".a[]")).pipe(console()), ForEach.class).steps();
        assertThrows(UnsupportedOperationException.class, () -> forEachSteps.add(step));

        Execute execute = buildFlow(execute(TARGET).requiredInput("a").inputVariable("a", jqpath(".a")), Execute.class);
        List<String> requiredInputs = execute.requiredInputs();
        Map<String, Query> inputVariables = execute.inputVariables();
        assertThrows(UnsupportedOperationException.class, () -> requiredInputs.add("b"));
        assertThrows(UnsupportedOperationException.class, () -> inputVariables.put("b", query));

        Set<String> requiredOutputs = buildFlow(process("processor").output("x"), Process.class).requiredOutputs();
        assertThrows(UnsupportedOperationException.class, () -> requiredOutputs.add("y"));

        Map<String, Object> state = buildFlow(addContent("${position}", "entry").storeState("k", "v"), AddContent.class).state();
        assertThrows(UnsupportedOperationException.class, () -> state.put("other", "w"));
    }

    @Test
    void thatAFlowRecordDoesNotChangeWhenItsBuilderChanges() {
        GetBuilder getBuilder = get("get").url(URL).header("Accept", "application/json").pipe(console()).returnVariables("next");
        Get get = buildFlow(getBuilder, Get.class);
        getBuilder.header("Accept", "text/plain").header("Other", "value").pipe(publish("${position}")).returnVariables("more")
                .validate(status().success(201));
        assertEquals(Map.of("Accept", List.of("application/json")), get.headers());
        assertEquals(List.of(new Console()), get.steps());
        assertEquals(List.of("next"), get.returnVariables());
        assertEquals(List.of(status().success(200).build()), get.responseValidators());

        PaginateBuilder paginateBuilder = paginate("loop").variable("from", "1").iterate(execute(TARGET)).until(whenVariableIsNull("next"));
        Paginate paginate = buildFlow(paginateBuilder, Paginate.class);
        paginateBuilder.variable("to", "2").iterate(execute(TARGET));
        assertEquals(Map.of("from", "1"), paginate.variables());
        assertEquals(1, paginate.targets().size());

        ExecuteBuilder executeBuilder = execute(TARGET).inputVariable("a", jqpath(".a"));
        Execute execute = buildFlow(executeBuilder, Execute.class);
        executeBuilder.inputVariable("b", jqpath(".b")).requiredInput("b");
        assertEquals(List.of("a"), List.copyOf(execute.inputVariables().keySet()));
        assertEquals(List.of(), execute.requiredInputs());

        NextPageBuilder nextPageBuilder = nextPage().output("next", xpath("/a"));
        NextPage nextPage = buildFlow(nextPageBuilder, NextPage.class);
        nextPageBuilder.output("other", xpath("/b"));
        assertEquals(List.of("next"), List.copyOf(nextPage.outputs().keySet()));

        ParallelBuilder parallelBuilder = parallel(xpath("/a")).variable("position", xpath("/a/id"));
        Parallel parallel = buildFlow(parallelBuilder, Parallel.class);
        parallelBuilder.variable("other", xpath("/a/other")).pipe(console());
        assertEquals(List.of("position"), List.copyOf(parallel.variables().keySet()));
        assertEquals(List.of(), parallel.steps());

        ProcessBuilder processBuilder = process("processor").output("x");
        Process process = buildFlow(processBuilder, Process.class);
        processBuilder.output("y");
        assertEquals(Set.of("x"), process.requiredOutputs());

        AddContentBuilder addContentBuilder = addContent("${position}", "entry").storeState("k", "v");
        AddContent addContent = buildFlow(addContentBuilder, AddContent.class);
        addContentBuilder.storeState("other", "w");
        assertEquals(Map.of("k", "v"), addContent.state());
    }

    @Test
    void thatANullVariableStateOrHeaderValueSurvivesInAFlowRecord() {
        Paginate paginate = buildFlow(paginate("loop").variable("first", "1").variable("nothing", null).variable("last", "2")
                .iterate(execute(TARGET)).until(whenVariableIsNull("next")), Paginate.class);
        assertEquals(List.of("first", "nothing", "last"), List.copyOf(paginate.variables().keySet()));
        assertNull(paginate.variables().get("nothing"));

        AddContent addContent = buildFlow(addContent("${position}", "entry").storeState("first", "1").storeState("nothing", null)
                .storeState("last", 2), AddContent.class);
        assertEquals(List.of("first", "nothing", "last"), List.copyOf(addContent.state().keySet()));
        assertTrue(addContent.state().containsKey("nothing"));
        assertNull(addContent.state().get("nothing"));

        Get get = buildFlow(get("get").url(URL).header("Accept", null), Get.class);
        assertEquals(Collections.singletonList(null), get.headers().get("Accept"));
    }

    @Test
    void thatTheInputVariablesOfAnExecuteKeepTheWrittenOrder() {
        Execute execute = buildFlow(execute(TARGET).inputVariable("zeta", jqpath(".z")).inputVariable("alpha", jqpath(".a"))
                .inputVariable("mu", jqpath(".m")).requiredInput("zeta").requiredInput("alpha"), Execute.class);
        assertEquals(List.of("zeta", "alpha", "mu"), List.copyOf(execute.inputVariables().keySet()));
        assertEquals(List.of("zeta", "alpha"), execute.requiredInputs());
    }

    @Test
    void thatTheTextAFlowNodeEvaluatesIsATemplateOrAnExpression() {
        assertEquals(new Template(URL + "${page}"), buildFlow(get("get").url(URL + "${page}"), Get.class).url());
        assertEquals(new Template(URL), buildFlow(post("post").url(URL), Post.class).url());
        assertEquals(new Template(URL), buildFlow(put("put").url(URL), Put.class).url());
        assertEquals(new Template(URL), buildFlow(delete("delete").url(URL), Delete.class).url());
        AddContent addContent = buildFlow(addContent("${position}", "entry-${kind}"), AddContent.class);
        assertEquals(new Expression("${position}"), addContent.positionVariableExpression());
        assertEquals(new Template("entry-${kind}"), addContent.contentKey());
        assertEquals(new Expression("${position}"), buildFlow(publish("${position}"), Publish.class).positionVariableExpression());
        // a text that is not given stays absent
        assertNull(buildFlow(get("get"), Get.class).url());
        assertNull(buildFlow(addContent(null, null), AddContent.class).contentKey());
    }

    @Test
    void thatASpecificationPrintsItsIdsButNoNode() {
        Specification specification = Specification.start("records", "records", "holder")
                .function(get("holder").url(URL + "?token=s3cr3t").header("Authorization", "Bearer s3cr3t"))
                .end();
        String text = specification.toString();
        assertTrue(text.contains("records") && text.contains("holder"), text);
        assertFalse(text.contains("s3cr3t") || text.contains(URL), text);
        Map<String, Node> functions = specification.functions();
        Node function = specification.startFunction();
        assertThrows(UnsupportedOperationException.class, () -> functions.put("other", function));
    }

    @Test
    void thatAFlowContextPrintsNamesAndKeysButNoValue() {
        String text = context().header("Authorization", "Bearer s3cr3t").variable("password", "pa55word")
                .globalState("global.topic", "topic").build().toString();
        assertTrue(text.contains("Authorization") && text.contains("password") && text.contains("global.topic"), text);
        assertFalse(text.contains("s3cr3t") || text.contains("pa55word"), text);
    }

    // a record prints every component unless it says otherwise: the ones that may hold a secret print none of it
    @Test
    void thatTheRecordsThatMayHoldASecretPrintNoValue() {
        Security security = security().sslBundleName("bundle")
                .identity(jwt("identity", headerClaims().alg("RS256"), claims().issuer("cl1ent-id").claim("scope", "sc0pe")))
                .build();
        BodyPublisher plain = (BodyPublisher) build(bodyPublisher().plainText("client_secret=s3cr3t"));
        BodyPublisher parts = (BodyPublisher) build(bodyPublisher().textPart("field", "pa55word"));
        BodyPublisher token = (BodyPublisher) build(bodyPublisher().urlEncoded(jwtToken().identityId("identity")
                .bindTo("JWT_GRANT").token("assertion=${JWT_GRANT}&client_secret=s3cr3t")));

        // an operation's URL, header values, body and steps, and the values of an AddContent's state
        String secretUrl = URL + "?token=s3cr3t";
        Get get = buildFlow(get("get-function").url(secretUrl).header("Authorization", "Bearer s3cr3t")
                .pipe(addContent("${position}", "entry").storeState("password", "pa55word")), Get.class);
        Post post = buildFlow(post("post-function").url(secretUrl).header("Authorization", "Bearer s3cr3t")
                .data(bodyPublisher().plainText("client_secret=s3cr3t")), Post.class);
        Put put = buildFlow(put("put-function").url(secretUrl).header("Authorization", "Bearer s3cr3t"), Put.class);
        Delete delete = buildFlow(delete("delete-function").url(secretUrl).header("Authorization", "Bearer s3cr3t"), Delete.class);
        AddContent addContent = buildFlow(addContent("${position}", "entry-${kind}").storeState("password", "pa55word"), AddContent.class);
        Paginate paginate = buildFlow(paginate("loop").variable("apiKey", "s3cr3t").iterate(execute(TARGET))
                .until(whenVariableIsNull("next")), Paginate.class);

        String text = String.join(" ", security.toString(), plain.toString(), parts.toString(), token.toString(),
                get.toString(), post.toString(), put.toString(), delete.toString(), addContent.toString(),
                paginate.toString());

        assertFalse(text.contains("cl1ent-id") || text.contains("sc0pe") || text.contains("s3cr3t")
                || text.contains("pa55word") || text.contains("assertion="), text);
        assertTrue(text.contains("bundle") && text.contains("identity") && text.contains("field")
                && text.contains("JWT_GRANT"), text);
        assertTrue(text.contains("Get[id=get-function]") && text.contains("Post[id=post-function]")
                && text.contains("Put[id=put-function]") && text.contains("Delete[id=delete-function]"), text);
        assertTrue(text.contains("${position}") && text.contains("entry-${kind}") && text.contains("password"), text);
        assertTrue(text.contains("Paginate[id=loop, variables=[apiKey], targets=[" + TARGET + "]]"), text);
    }

    // A7: two codes are a list of two codes; a range has its own name
    @Test
    void thatTwoCodesAreAListAndARangeHasItsOwnName() {
        HttpStatusValidationBuilder list = status().success(204, 404);
        HttpStatusValidationBuilder range = status().successRange(204, 404);

        assertEquals(status().success(204).success(404).<HttpStatusValidation>build(), list.<HttpStatusValidation>build());
        HttpStatusValidationBuilder known = status();
        HttpStatus.range(204, 404).forEach(code -> known.success(code.code()));
        assertEquals(known.<HttpStatusValidation>build(), range.<HttpStatusValidation>build());
        assertTrue(HttpStatus.range(204, 404).size() > 2, "the range holds the known codes between");

        assertEquals(status().fail(400).fail(500).<HttpStatusValidation>build(), status().fail(400, 500).<HttpStatusValidation>build());
        assertEquals(List.of(500, 501, 502, 503, 504, 505), HttpStatus.range(500, 599).stream().map(HttpStatus::code).toList());
    }
}
