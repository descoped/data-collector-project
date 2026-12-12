package io.descoped.dc.testkit;

import io.descoped.dc.api.model.Specification;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.opentest4j.AssertionFailedError;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The texts a module keeps: one in the formatter's layout that prints back to its model and passes dc's check is held;
 * one out of the layout, one with a mistake and one dc's check refuses are not; a folder gives a test of each text.
 */
class SpecificationTextsTest {

    @Test
    void aTextInTheLayoutThatPrintsBackIsHeld(@TempDir Path folder) throws Throwable {
        Files.writeString(folder.resolve("b-spec.dc"), SpecificationCaseTest.EVENTS);
        Files.writeString(folder.resolve("a-spec.dc"), SpecificationCaseTest.EVENTS.replace("events", "others"));
        Files.writeString(folder.resolve("notes.txt"), "not a text");

        Specification model = SpecificationTexts.assertHeld(folder.resolve("b-spec.dc"));
        assertEquals("events", model.id());

        List<DynamicTest> tests = SpecificationTexts.eachIn(folder).toList();
        assertEquals(List.of("a-spec.dc", "b-spec.dc"), tests.stream().map(DynamicTest::getDisplayName).toList());
        for (DynamicTest test : tests) {
            test.getExecutable().execute();
        }
    }

    @Test
    void aTextThatIsNotHeldFailsWithWhy() {
        String loose = SpecificationCaseTest.EVENTS.replace("  topic", "topic");
        AssertionFailedError layout = assertThrows(AssertionFailedError.class,
                () -> SpecificationTexts.assertHeld("loose.dc", loose));
        assertTrue(layout.getMessage().contains("not in the formatter's layout"), layout::getMessage);

        String mistaken = SpecificationCaseTest.EVENTS.replace("store entry", "store");
        AssertionFailedError mistake = assertThrows(AssertionFailedError.class,
                () -> SpecificationTexts.assertHeld("mistake.dc", mistaken));
        assertTrue(mistake.getMessage().contains("mistake.dc"), mistake::getMessage);

        // a parameter the text never names a value for, which reads, prints, but does not pass the check
        String unnamed = SpecificationCaseTest.EVENTS.replace("kind=${kind}", "kind=${unknown}");
        AssertionFailedError refused = assertThrows(AssertionFailedError.class,
                () -> SpecificationTexts.assertHeld("refused.dc", unnamed));
        assertTrue(refused.getMessage().contains("does not pass dc's check"), refused::getMessage);
    }

    @Test
    void aFolderWithoutATextFails(@TempDir Path folder) throws IOException {
        Files.writeString(folder.resolve("notes.txt"), "not a text");
        assertThrows(AssertionFailedError.class, () -> SpecificationTexts.eachIn(folder));
    }
}
