package io.descoped.dc.collectors.tolltvinn;

import io.descoped.dc.testkit.SpecificationTexts;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.nio.file.Path;
import java.util.stream.Stream;

/**
 * The texts of the collector: each is in the formatter's layout, reads without an error, prints back to its model, and
 * passes dc's check, as the server checks the body of {@code PUT /tasks}.
 */
class SpecificationTextsTest {

    @TestFactory
    Stream<DynamicTest> eachTextIsHeld() {
        return SpecificationTexts.eachIn(Path.of("specs"));
    }
}
