package io.descoped.dc.samples.connector;

import io.descoped.dc.api.grammar.Field;
import io.descoped.dc.api.grammar.Line;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Secret;
import io.descoped.dc.api.model.Setting;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;
import io.descoped.dc.test.connector.CatalogConnector;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A model of the test connector {@code catalog 1} that an application builds in code, not from a text, is checked
 * line by line before a worker is made of it: a line whose word the connector does not have, a field of no slot, and
 * a secret or a setting in any line are refused, so the gate of secrets and settings never hangs on the model coming
 * from a text.
 */
class ConnectorModelTest {

    private static final String TEXT = """
            specification CATALOG "Collect a catalog" {
              uses api 1, catalog 1
              topic "catalog"
              source "https://catalog.test"

              catalog books {
                shelves all {
                }
              }
            }
            """;

    @Test
    void aModelBuiltInCodeIsRefusedLineByLine() {
        ReadResult read = SpecificationReader.read("catalog.dc", TEXT, SpecificationCheck.language());
        assertEquals(List.of(), read.diagnostics());
        Specification model = read.specification();
        Connector connector = (Connector) model.functions().get("books");
        Line unknown = new Line("shelfs", Map.of("shelf", List.of(new Field.Text(new Secret("catalog.key")))),
                Set.of(), List.of());
        Line setting = new Line("tag", Map.of("label", List.of(new Field.Text(new Setting("catalog.label")))),
                Set.of(), List.of());
        Map<String, Function> functions = new LinkedHashMap<>();
        functions.put("books", new Connector("books", CatalogConnector.NAME, null,
                List.of(connector.lines().getFirst(), unknown, setting)));
        Map<String, FeatureVersion> uses = new LinkedHashMap<>(model.uses());
        Specification built = new Specification(model.id(), model.name(), uses, model.topic(), model.parameters(),
                model.source(), model.logins(), functions, "books");

        PlanException refused = assertThrows(PlanException.class, () -> Worker.newBuilder()
                .specification(built)
                .build());
        List<String> codes = refused.diagnostics().stream().filter(Diagnostic::isError).map(Diagnostic::code)
                .toList();
        assertEquals(List.of("connector.unknown-word", "connector.secret", "connector.unknown-slot",
                "connector.hidden-value"), codes);
        for (Diagnostic diagnostic : refused.diagnostics()) {
            assertFalse(diagnostic.message().contains("catalog.key")
                    || diagnostic.message().contains("catalog.label"), diagnostic::message);
        }
    }
}
