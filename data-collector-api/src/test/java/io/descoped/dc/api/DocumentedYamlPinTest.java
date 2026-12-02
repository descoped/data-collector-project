package io.descoped.dc.api;

import io.descoped.dc.api.node.builder.SpecificationBuilder;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pin (plan row 0.5a): the YAML sample in docs/specification-dsl.md ("Specification.deserialize reads the same
 * structure written as YAML") is what dc writes for the JSON example above it, and reading the YAML dc writes back
 * gives the same specification. The test reads the two blocks from the document, so the document cannot drift from
 * the code.
 */
class DocumentedYamlPinTest {

    static Path repository() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            if (Files.isRegularFile(dir.resolve("docs").resolve("specification-dsl.md"))) {
                return dir;
            }
        }
        throw new IllegalStateException("docs/specification-dsl.md not found above " + Path.of("").toAbsolutePath());
    }

    // the fenced block of a language: the last one before the first block of the other language, or that first block
    static String block(List<String> lines, String language, boolean lastBeforeYaml) {
        int yaml = lines.indexOf("```yaml");
        int start = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).equals("```" + language) && (!lastBeforeYaml || i < yaml)) {
                start = i;
                if (!lastBeforeYaml) {
                    break;
                }
            }
        }
        assertTrue(start >= 0, "no ```" + language + " block");
        int end = start + 1;
        while (end < lines.size() && !lines.get(end).equals("```")) {
            end++;
        }
        assertTrue(end < lines.size(), "the ```" + language + " block is not closed");
        return String.join("\n", lines.subList(start + 1, end)) + "\n";
    }

    @Test
    void thatTheDocumentedYamlIsWhatDcWritesAndReads() throws IOException {
        List<String> lines = Files.readAllLines(repository().resolve("docs").resolve("specification-dsl.md"));
        String json = block(lines, "json", true);
        String documentedYaml = block(lines, "yaml", false);

        SpecificationBuilder fromJson = Specification.deserialize(json);
        String written = fromJson.serializeAsYaml();
        String indented = documentedYaml.lines().map(line -> "  " + line).reduce("", (a, b) -> a + b + "\n");
        assertTrue(written.contains(indented), () -> "dc writes the documented function under functions:\n" + written);

        SpecificationBuilder fromYaml = Specification.deserialize(written);
        assertEquals(fromJson.serialize(), fromYaml.serialize(), "the YAML reads back as the same specification");
    }
}
