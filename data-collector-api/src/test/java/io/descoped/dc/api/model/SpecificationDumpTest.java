package io.descoped.dc.api.model;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The dump of three models built by hand, each against a golden file in {@code src/test/resources/page-model}: two
 * follow their documents in data-collector-dsl line by line, the third has every kind and every optional part. A
 * missing golden file is written and the test fails, so that it is read before it is kept. Run with
 * {@code -Dgolden.update=true} to rewrite the golden files after a deliberate change, and read their diff.
 */
class SpecificationDumpTest {

    private static final String UPDATE_PROPERTY = "golden.update";
    private static final Path GOLDEN = Path.of("src/test/resources/page-model");
    // the kind that starts a line: the line of a record
    private static final Pattern RECORD_LINE = Pattern.compile("^ *([A-Z][A-Za-z]*)", Pattern.MULTILINE);

    @Test
    void enhetsregisteretTestSpec() {
        String dump = SpecificationDump.dump(Models.enhetsregisteretTest());
        assertEquals(golden("enhetsregisteret-test-spec.txt", dump), dump);
    }

    @Test
    void tokenExchangeSpec() {
        String dump = SpecificationDump.dump(Models.tokenExchange());
        assertEquals(golden("token-exchange-spec.txt", dump), dump);
    }

    @Test
    void everyKind() {
        String dump = SpecificationDump.dump(Models.everyKind());
        assertEquals(golden("every-kind.txt", dump), dump);
    }

    // a kind added to a family later cannot be left out of the dump: the model with every kind must print it
    @Test
    void everyPermittedKindOfEveryFamilyIsInTheDump() {
        Set<String> printed = recordLines(SpecificationDump.dump(Models.everyKind()));
        Set<Class<?>> families = Models.types().stream().filter(Class::isSealed).collect(Collectors.toSet());
        assertFalse(families.isEmpty());
        Set<String> permitted = families.stream()
                .flatMap(family -> Arrays.stream(family.getPermittedSubclasses()))
                .map(Class::getSimpleName)
                .collect(Collectors.toCollection(TreeSet::new));
        Set<String> records = Models.types().stream().filter(Class::isRecord).map(Class::getSimpleName)
                .collect(Collectors.toCollection(TreeSet::new));
        assertEquals(Set.of(), difference(permitted, printed), "permitted kinds missing from the dump");
        assertEquals(Set.of(), difference(records, printed), "records missing from the dump");
    }

    @Test
    void theDumpRefusesNull() {
        assertThrows(NullPointerException.class, () -> SpecificationDump.dump(null));
    }

    private static Set<String> recordLines(String dump) {
        Set<String> kinds = new TreeSet<>();
        Matcher matcher = RECORD_LINE.matcher(dump);
        while (matcher.find()) {
            kinds.add(matcher.group(1));
        }
        return kinds;
    }

    private static Set<String> difference(Set<String> all, Set<String> seen) {
        Set<String> missing = new TreeSet<>(all);
        missing.removeAll(seen);
        return missing;
    }

    // the golden text; a missing golden file, or any with -Dgolden.update=true, is written from the actual text
    private static String golden(String name, String actual) {
        Path file = GOLDEN.resolve(name);
        try {
            boolean exists = Files.exists(file);
            if (Boolean.getBoolean(UPDATE_PROPERTY) || !exists) {
                Files.createDirectories(GOLDEN);
                Files.writeString(file, actual, StandardCharsets.UTF_8);
                if (!exists) {
                    fail("Wrote the new golden file " + file + "; check it and run again");
                }
            }
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
