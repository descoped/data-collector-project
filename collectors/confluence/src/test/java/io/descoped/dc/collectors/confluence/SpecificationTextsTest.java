package io.descoped.dc.collectors.confluence;

import io.descoped.dc.testkit.SpecificationTexts;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The texts of the collector: each is in the formatter's layout, reads without an error, prints back to its model, and
 * passes dc's check, as the server checks the body of {@code PUT /tasks}; and the two are one text with two logins.
 */
class SpecificationTextsTest {

    @TestFactory
    Stream<DynamicTest> eachTextIsHeld() {
        return SpecificationTexts.eachIn(Path.of("specs"));
    }

    // the two texts of the Confluence collector are one text with two logins: what is left when each login's lines are
    // taken out is the same, so that a change to a listing cannot be made in one and left out of the other
    @Test
    void theTwoTextsDifferInTheirLoginOnly() throws IOException {
        List<String> oauth = new ArrayList<>();
        boolean inLogin = false;
        for (String line : Files.readAllLines(Path.of("specs/confluence-spec.dc"))) {
            if (line.equals("  auth atlassian oauth {")) {
                inLogin = true;
            } else if (inLogin) {
                inLogin = !line.equals("  }");
            } else if (!line.startsWith("specification ") && !line.startsWith("  uses ") && !line.equals("    auth atlassian")) {
                oauth.add(line);
            }
        }
        List<String> token = new ArrayList<>();
        for (String line : Files.readAllLines(Path.of("specs/confluence-token-spec.dc"))) {
            if (!line.startsWith("specification ") && !line.startsWith("  uses ")
                    && !line.startsWith("  // the service account's scoped API token")
                    && !line.startsWith("  parameter token = ") && !line.startsWith("    header Authorization = ")) {
                token.add(line);
            }
        }
        assertEquals(withoutRepeatedBlanks(oauth), withoutRepeatedBlanks(token));
    }

    private static List<String> withoutRepeatedBlanks(List<String> lines) {
        List<String> kept = new ArrayList<>();
        for (String line : lines) {
            if (!line.isEmpty() || kept.isEmpty() || !kept.get(kept.size() - 1).isEmpty()) {
                kept.add(line);
            }
        }
        return kept;
    }
}
