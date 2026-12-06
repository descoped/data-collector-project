package io.descoped.dc.dsl.model;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Nothing in a text makes the reader throw: each of the 16 documents, damaged 200 times by a seeded random (a line
 * deleted, repeated or swapped with the next, a number changed, a block dropped), reads to a model or to diagnostics,
 * never both and never neither. And a valid text of 2 MB reads.
 */
class RobustnessTest {

    private static final int DAMAGES = 200;
    private static final String[] NUMBERS = {"0", "1", "99", "600", "3000000000", "9999999999999999999"};

    @TestFactory
    Stream<DynamicTest> aDamagedDocumentGivesAModelOrDiagnostics() {
        return Texts.documents().stream().map(document -> DynamicTest.dynamicTest(Texts.name(document), () -> {
            List<String> lines = Texts.read(document).lines().toList();
            Random random = new Random(Texts.name(document).hashCode());
            int models = 0;
            for (int i = 0; i < DAMAGES; i++) {
                ReadResult result = SpecificationReader.read("damaged.dc", damage(lines, random));
                if (result.hasErrors()) {
                    assertNull(result.specification());
                    assertNull(result.sourceMap());
                } else {
                    assertNotNull(result.specification());
                    assertNotNull(result.sourceMap());
                    models++;
                }
            }
            assertTrue(models < DAMAGES, "no damage gave a diagnostic");
        }));
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void aValidTextOfTwoMegabytesReads() {
        StringBuilder text = new StringBuilder("specification LARGE \"large\" {\n  uses api 1, jq 1, regex 1\n  topic \"large\"\n");
        int functions = 0;
        while (text.length() < 2 * 1024 * 1024) {
            text.append("\n  get f").append(functions).append(" \"https://example.org/").append(functions)
                    .append("\" {\n    header Authorization = \"Bearer ${token}\"\n    accept 200, 404\n")
                    .append("    items jq '.items[]' key jq '.id' | regex '[0-9]+' {\n")
                    .append("      store entry with {\n        id = \"${position}\"\n      }\n")
                    .append("      call f").append(functions + 1).append("(id = jq '.id')\n")
                    .append("    }\n  }\n");
            functions++;
        }
        text.append("\n  get f").append(functions).append(" \"https://example.org\" {\n    store last\n  }\n}\n");
        ReadResult result = Texts.valid(text.toString());
        assertEquals(functions + 1, result.specification().functions().size());
        assertTrue(result.sourceMap().step("f" + (functions - 1), 0, 1).isPresent());
    }

    private static String damage(List<String> lines, Random random) {
        List<String> damaged = new ArrayList<>(lines);
        int line = random.nextInt(damaged.size());
        switch (random.nextInt(5)) {
            case 0 -> damaged.remove(line);
            case 1 -> damaged.add(line, damaged.get(line));
            case 2 -> {
                if (line + 1 < damaged.size()) {
                    damaged.set(line, damaged.set(line + 1, damaged.get(line)));
                }
            }
            case 3 -> damaged.set(line, damaged.get(line).replaceFirst("[0-9]+",
                    NUMBERS[random.nextInt(NUMBERS.length)]));
            default -> dropBlock(damaged, line);
        }
        return String.join("\n", damaged) + "\n";
    }

    // drops the block that opens at the first line from the given one that ends with '{', up to its '}'
    private static void dropBlock(List<String> lines, int from) {
        int start = from;
        while (start < lines.size() && !lines.get(start).endsWith("{")) {
            start++;
        }
        if (start == lines.size()) {
            return;
        }
        int depth = 0;
        int end = start;
        do {
            String text = lines.get(end);
            depth += (int) (text.chars().filter(c -> c == '{').count() - text.chars().filter(c -> c == '}').count());
            end++;
        } while (depth > 0 && end < lines.size());
        lines.subList(start, end).clear();
    }
}
