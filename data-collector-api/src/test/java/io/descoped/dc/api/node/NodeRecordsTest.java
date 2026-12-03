package io.descoped.dc.api.node;

import io.descoped.dc.api.http.HttpStatus;
import io.descoped.dc.api.node.builder.BodyPublisherBuilder;
import io.descoped.dc.api.node.builder.BuildContext;
import io.descoped.dc.api.node.builder.HttpStatusValidationBuilder;
import io.descoped.dc.api.node.builder.JwtClaims;
import io.descoped.dc.api.node.builder.JwtHeaderClaims;
import io.descoped.dc.api.node.builder.LeafNodeBuilder;
import io.descoped.dc.api.node.builder.NodeBuilder;
import io.descoped.dc.api.node.builder.SecurityBuilder;
import io.descoped.dc.api.node.builder.SpecificationContextBuilder;
import io.descoped.dc.api.node.builder.StringBodyPublisherProducerBuilder;
import io.descoped.dc.api.node.builder.XmlTokenBuilder;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static io.descoped.dc.api.Builders.body;
import static io.descoped.dc.api.Builders.bodyContains;
import static io.descoped.dc.api.Builders.bodyPublisher;
import static io.descoped.dc.api.Builders.claims;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.eval;
import static io.descoped.dc.api.Builders.headerClaims;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.jsonToken;
import static io.descoped.dc.api.Builders.jwt;
import static io.descoped.dc.api.Builders.jwtToken;
import static io.descoped.dc.api.Builders.regex;
import static io.descoped.dc.api.Builders.security;
import static io.descoped.dc.api.Builders.status;
import static io.descoped.dc.api.Builders.statusCode;
import static io.descoped.dc.api.Builders.whenExpressionIsTrue;
import static io.descoped.dc.api.Builders.whenVariableIsNull;
import static io.descoped.dc.api.Builders.xpath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// the kinds that are not flow nodes are records: built from equal builders they are equal, they hold unmodifiable
// copies of their collections, and building does not change the builder
class NodeRecordsTest {

    private static final Security SECURITY = security()
            .identity(jwt("identity", headerClaims().alg("RS256").x509CertChain("bundle"), claims().issuer("${clientId}")))
            .build();

    // a kind, and a builder of it made afresh on each call
    record Kind(String name, Supplier<?> builder) {
    }

    static List<Kind> kinds() {
        return List.of(
                new Kind("JqPath", () -> jqpath(".a")),
                new Kind("XPath", () -> xpath("/a")),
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

    static String serialize(Object builder) {
        return switch (builder) {
            case LeafNodeBuilder leaf -> leaf.serialize();
            case NodeBuilder node -> node.serialize();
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
            assertEquals(built, other, kind.name());
            assertEquals(built.hashCode(), other.hashCode(), kind.name());
        }
    }

    @Test
    void thatBuildingTwiceGivesEqualRecordsAndLeavesTheBuilderAsItWas() {
        for (Kind kind : kinds()) {
            Object builder = kind.builder().get();
            String before = serialize(builder);
            Object first = build(builder);
            Object second = build(builder);
            assertEquals(first, second, kind.name());
            assertEquals(before, serialize(builder), kind.name());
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

        String text = String.join(" ", security.toString(), plain.toString(), parts.toString(), token.toString());

        assertFalse(text.contains("cl1ent-id") || text.contains("sc0pe") || text.contains("s3cr3t")
                || text.contains("pa55word") || text.contains("assertion="), text);
        assertTrue(text.contains("bundle") && text.contains("identity") && text.contains("field")
                && text.contains("JWT_GRANT"), text);
    }
}
