package io.descoped.dc.core;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.node.BodyPublisher;
import io.descoped.dc.api.node.FormEncoding;
import io.descoped.dc.api.node.Security;
import io.descoped.dc.api.node.builder.BodyPublisherBuilder;
import io.descoped.dc.api.node.builder.BuildContext;
import io.descoped.dc.api.node.builder.JwtClaims;
import io.descoped.dc.api.node.builder.JwtHeaderClaims;
import io.descoped.dc.api.node.builder.JwtIdentityBuilder;
import io.descoped.dc.api.node.builder.SecurityBuilder;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Inject;
import java.util.Map;

import static io.descoped.dc.api.Builders.bodyPublisher;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.jwtToken;
import static io.descoped.dc.api.Builders.paginate;
import static io.descoped.dc.api.Builders.post;
import static io.descoped.dc.api.Builders.sequence;
import static io.descoped.dc.api.Builders.status;
import static io.descoped.dc.api.Builders.whenVariableIsNull;
import static io.descoped.dc.api.Builders.xpath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@ExtendWith(TestServerExtension.class)
public class PostTest {

    private static final Logger LOG = LoggerFactory.getLogger(PostTest.class);

    @Inject
    TestServer testServer;

    @Test
    void buildBodyPublisher() {
        BodyPublisherBuilder builder = bodyPublisher();
        builder.urlEncoded("foo=bar&foobar=baz");
        BodyPublisher bodyPublisher = builder.build(null);
        assertEquals(FormEncoding.APPLICATION_X_WWW_FORM_URLENCODED, bodyPublisher.encoding());
    }

    @Test
    void buildIdentityBodyPublisher() {
        BodyPublisherBuilder bodyPublisherBuilder = bodyPublisher();
        bodyPublisherBuilder.urlEncoded(jwtToken().identityId("test").bindTo("JWT_GRANT").token("grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&assertion=${JWT_GRANT}"));

        Security securityNode = new SecurityBuilder().identity(new JwtIdentityBuilder("test", new JwtHeaderClaims(), new JwtClaims())).build();
        BuildContext buildContext = BuildContext.of(securityNode);

        BodyPublisher bodyPublisher = bodyPublisherBuilder.build(buildContext);

        assertEquals(FormEncoding.APPLICATION_X_WWW_FORM_URLENCODED, bodyPublisher.encoding());

        LOG.trace("serialized: {}", bodyPublisherBuilder.serialize());
    }

    @Test
    void authorizeResource() {
        ExecutionContext output = Worker.newBuilder()
                .specification(Specification.start("AUTHORIZE", "Authorize", "authorize")
                        .configure(context()
                                .topic("topic")
                                .variable("fromPosition", 1)
                        )
                        .function(post("authorize")
                                .url(testServer.testURL("/api/authorize"))
                                .data(bodyPublisher()
                                        .urlEncoded("grant_type=password&user=${ENV.ns_username}&password=${ENV.ns_password}")
                                )
                                .validate(status().successRange(200, 299))
                                .pipe(execute("loop")
                                        .inputVariable("accessToken", jqpath(".access_token"))
                                )
                        )
                        .function(paginate("loop")
                                .variable("fromPosition", "${nextPosition}")
                                .addPageContent("fromPosition")
                                .iterate(execute("page")
                                        .requiredInput("accessToken")
                                )
                                .prefetchThreshold(150)
                                .until(whenVariableIsNull("nextPosition"))
                        )
                        .function(get("page")
                                .header("Accept", "application/xml")
                                .header("Authorization", "Bearer ${accessToken}")
                                .url(testServer.testURL("/api/events?position=${fromPosition}&pageSize=0"))
                                .pipe(sequence(xpath("/feed/entry"))
                                        .expected(xpath("/entry/id"))
                                )
                        )
                )
                .configuration(Map.of("spec.ns_username", "user", "spec.ns_password", "pass"))
                .build()
                .run();
        assertNotNull(output);
    }
}

