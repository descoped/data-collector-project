package io.descoped.dc.core.executor;

import io.descoped.dc.api.Specification;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.get;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpecificationRunTest {

    // the run value is a record: without its own toString it would print every header and variable value
    @Test
    void thatTheRunValuePrintsNamesButNoValue() {
        Specification specification = Specification.start("id", "name", "list")
                .configure(context()
                        .topic("specification-topic")
                        .header("Authorization", "Bearer s3cr3t")
                        .variable("password", "pa55word"))
                .function(get("list").url("http://localhost/list?api_key=k3y"))
                .end();

        String text = SpecificationRun.of(specification, "run-topic", Map.of("apiKey", "w0rk3r")).toString();

        assertTrue(text.contains("run-topic") && text.contains("Authorization")
                && text.contains("password") && text.contains("global.topic")
                && text.contains("apiKey"), text);
        assertFalse(text.contains("s3cr3t") || text.contains("pa55word") || text.contains("k3y")
                || text.contains("w0rk3r"), text);
    }
}
