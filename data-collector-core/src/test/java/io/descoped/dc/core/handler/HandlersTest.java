package io.descoped.dc.core.handler;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.handler.DocumentParserFeature;
import io.descoped.dc.api.node.AddContent;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.Body;
import io.descoped.dc.api.node.BodyContains;
import io.descoped.dc.api.node.BodyPublisher;
import io.descoped.dc.api.node.Console;
import io.descoped.dc.api.node.Delete;
import io.descoped.dc.api.node.Eval;
import io.descoped.dc.api.node.Execute;
import io.descoped.dc.api.node.ForEach;
import io.descoped.dc.api.node.Get;
import io.descoped.dc.api.node.HttpStatusRetryWhile;
import io.descoped.dc.api.node.HttpStatusValidation;
import io.descoped.dc.api.node.JqPath;
import io.descoped.dc.api.node.JsonToken;
import io.descoped.dc.api.node.JwtIdentity;
import io.descoped.dc.api.node.JwtTokenBodyPublisherProducer;
import io.descoped.dc.api.node.NextPage;
import io.descoped.dc.api.node.Paginate;
import io.descoped.dc.api.node.Parallel;
import io.descoped.dc.api.node.Post;
import io.descoped.dc.api.node.Process;
import io.descoped.dc.api.node.Publish;
import io.descoped.dc.api.node.Put;
import io.descoped.dc.api.node.RegEx;
import io.descoped.dc.api.node.Sequence;
import io.descoped.dc.api.node.StringBodyPublisherProducer;
import io.descoped.dc.api.node.WhenExpressionIsTrue;
import io.descoped.dc.api.node.WhenVariableIsNull;
import io.descoped.dc.api.node.XPath;
import io.descoped.dc.api.node.XmlToken;
import io.descoped.dc.api.node.builder.XmlTokenBuilder;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Modifier;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.descoped.dc.api.Builders.addContent;
import static io.descoped.dc.api.Builders.body;
import static io.descoped.dc.api.Builders.bodyContains;
import static io.descoped.dc.api.Builders.bodyPublisher;
import static io.descoped.dc.api.Builders.claims;
import static io.descoped.dc.api.Builders.console;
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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HandlersTest {

    private static final String URL = "http://localhost/";

    record Case(Class<? extends Base> nodeType, Base node, Class<?> handlerClass) {
    }

    // one node of every type that has a handler, built as a specification builds it, with its expected handler
    static List<Case> cases() {
        // the nodes that need other nodes of the specification: an execute's target, a JWT identity
        Specification specification = Specification.start("handlers", "handlers", "page-loop")
                .configure(security()
                        .identity(jwt("identity", headerClaims().alg("RS256").x509CertChain("bundle"), claims().claim("foo", "bar"))))
                .function(paginate("page-loop")
                        .variable("from-position", "${next-position}")
                        .iterate(execute("page"))
                        .until(whenVariableIsNull("next-position")))
                .function(post("page")
                        .url(URL)
                        .data(bodyPublisher().urlEncoded(jwtToken().identityId("identity").bindTo("JWT").token("${JWT}"))))
                .end();
        Paginate paginateNode = (Paginate) specification.startFunction();
        Execute executeNode = paginateNode.targets().getFirst();
        JwtTokenBodyPublisherProducer jwtTokenNode = (JwtTokenBodyPublisherProducer) ((Post) specification.functions().get(executeNode.executeId()))
                .bodyPublisher().urlEncodedData();
        BodyPublisher bodyPublisherNode = bodyPublisher().plainText("text").build();

        List<Case> cases = new ArrayList<>();
        cases.add(new Case(AddContent.class, addContent("position", "entry").build(), AddContentHandler.class));
        cases.add(new Case(Body.class, body().build(), BodyHandler.class));
        cases.add(new Case(BodyContains.class, bodyContains(xpath("/a"), "text").build(), BodyContainsHandler.class));
        cases.add(new Case(BodyPublisher.class, bodyPublisherNode, BodyPublisherHandler.class));
        cases.add(new Case(Console.class, console().build(), ConsoleHandler.class));
        cases.add(new Case(Delete.class, delete("delete").url(URL).build(), DeleteHandler.class));
        cases.add(new Case(Eval.class, eval("${1}").build(), EvalHandler.class));
        cases.add(new Case(Execute.class, executeNode, ExecuteHandler.class));
        cases.add(new Case(ForEach.class, forEach(xpath("/a")).build(), ForEachHandler.class));
        cases.add(new Case(Get.class, get("get").url(URL).build(), GetHandler.class));
        cases.add(new Case(HttpStatusRetryWhile.class, statusCode().is(404, TimeUnit.SECONDS, 1).build(), HttpStatusRetryWhileHandler.class));
        cases.add(new Case(HttpStatusValidation.class, status().success(200).build(), HttpStatusValidationHandler.class));
        cases.add(new Case(JqPath.class, jqpath(".a").build(), JqPathHandler.class));
        cases.add(new Case(JsonToken.class, jsonToken().build(), JsonTokenHandler.class));
        cases.add(new Case(JwtTokenBodyPublisherProducer.class, jwtTokenNode, JwtTokenBodyPublisherProducerHandler.class));
        cases.add(new Case(NextPage.class, nextPage().output("next-position", xpath("/a")).build(), NextPageHandler.class));
        cases.add(new Case(Paginate.class, paginateNode, PaginateHandler.class));
        cases.add(new Case(Parallel.class, parallel(xpath("/a")).build(), ParallelHandler.class));
        cases.add(new Case(Post.class, post("post").url(URL).build(), PostHandler.class));
        cases.add(new Case(Process.class, process("processor").build(), ProcessHandler.class));
        cases.add(new Case(Publish.class, publish("position").build(), PublishHandler.class));
        cases.add(new Case(Put.class, put("put").url(URL).build(), PutHandler.class));
        cases.add(new Case(RegEx.class, regex(xpath("/a"), "a").build(), RegExHandler.class));
        cases.add(new Case(Sequence.class, sequence(xpath("/a")).expected(xpath("/a/id")).build(), SequenceHandler.class));
        cases.add(new Case(StringBodyPublisherProducer.class, bodyPublisherNode.plainText(), StringBodyPublisherProducerHandler.class));
        cases.add(new Case(WhenExpressionIsTrue.class, whenExpressionIsTrue("${true}").build(), WhenExpressionIsNotTrueHandler.class));
        cases.add(new Case(WhenVariableIsNull.class, whenVariableIsNull("next-position").build(), WhenVariableIsNullHandler.class));
        cases.add(new Case(XPath.class, xpath("/a").build(), XPathHandler.class));
        cases.add(new Case(XmlToken.class, new XmlTokenBuilder().build(), XmlTokenHandler.class));
        return cases;
    }

    @Test
    void thatEveryNodeTypeGetsItsHandler() {
        for (Case c : cases()) {
            // every node is a record, whose class is its type
            assertEquals(c.nodeType(), c.node().getClass(), c.nodeType().getName());
            AbstractHandler<Base> handler = Handlers.createHandlerFor(c.node());
            assertEquals(c.handlerClass(), handler.getClass(), c.nodeType().getName());
            assertSame(c.node(), handler.node, c.nodeType().getName());
        }
    }

    @Test
    void thatTheTableHasTheNodeTypesOfTheCases() {
        Set<Class<? extends Base>> nodeTypes = cases().stream().map(Case::nodeType).collect(Collectors.toSet());
        assertEquals(29, nodeTypes.size());
        assertEquals(nodeTypes, Handlers.nodeTypes());
    }

    @Test
    void thatEveryHandlerClassOfThePackageIsInTheTable() throws IOException, URISyntaxException {
        Set<Class<?>> handlerClasses = cases().stream().map(Case::handlerClass).collect(Collectors.toSet());
        Set<Class<?>> packageHandlerClasses = concreteHandlerClassesOfPackage();
        assertEquals(29, packageHandlerClasses.size());
        assertEquals(packageHandlerClasses, handlerClasses);
    }

    @Test
    void thatTheDocumentParsersResolve() {
        assertInstanceOf(JqPathParser.class, Handlers.createSupportHandlerFor(JqPath.class, DocumentParserFeature.class));
        assertInstanceOf(JsonTokenParser.class, Handlers.createSupportHandlerFor(JsonToken.class, DocumentParserFeature.class));
        assertInstanceOf(XPathParser.class, Handlers.createSupportHandlerFor(XPath.class, DocumentParserFeature.class));
        assertInstanceOf(XmlTokenParser.class, Handlers.createSupportHandlerFor(XmlToken.class, DocumentParserFeature.class));
    }

    @Test
    void thatANodeTypeWithoutHandlerFails() {
        JwtIdentity node = jwt("identity", headerClaims().alg("RS256").x509CertChain("bundle"), claims()).build();
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> Handlers.createHandlerFor(node));
        assertTrue(e.getMessage().contains(JwtIdentity.class.getName()), e.getMessage());
    }

    @Test
    void thatAQueryTypeWithoutDocumentParserFails() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> Handlers.createSupportHandlerFor(RegEx.class, DocumentParserFeature.class));
        assertTrue(e.getMessage().contains(RegEx.class.getName()), e.getMessage());
    }

    // the concrete AbstractHandler classes compiled into this package, read from the directory of the compiled classes:
    // the test expects them as a directory (Surefire on target/classes), not in a jar
    static Set<Class<?>> concreteHandlerClassesOfPackage() throws IOException, URISyntaxException {
        Path classes = Path.of(Handlers.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        String packageName = Handlers.class.getPackageName();
        Path packageDirectory = classes.resolve(packageName.replace('.', '/'));
        Set<Class<?>> handlerClasses = new HashSet<>();
        try (Stream<Path> files = Files.list(packageDirectory)) {
            for (Path file : files.filter(f -> f.getFileName().toString().endsWith(".class")).toList()) {
                String simpleName = file.getFileName().toString().replaceFirst("\\.class$", "");
                Class<?> type = load(packageName + "." + simpleName);
                if (AbstractHandler.class.isAssignableFrom(type) && !Modifier.isAbstract(type.getModifiers())) {
                    handlerClasses.add(type);
                }
            }
        }
        return handlerClasses;
    }

    private static Class<?> load(String name) {
        try {
            return Class.forName(name, false, Handlers.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }
}
