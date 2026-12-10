package io.descoped.dc.core.credential;

import io.descoped.dc.api.grammar.Field;
import io.descoped.dc.api.grammar.Line;
import io.descoped.dc.api.model.Secret;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.core.TextModels;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.module.ModuleReader;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The walk of {@link SecretPlaces} finds a {@code secret '...'} in the records of every package of the model, whatever
 * the layout of those packages: one text for each feature puts a secret where that feature's records hold a value, and
 * every package of the model that has records must be one of those the texts reach, so that a package added to the
 * model is not skipped by the walk unseen.
 */
class SecretPlacesTest {

    private static final String MODEL = Specification.class.getPackageName();

    // a secret in a request's header
    private static final String API = """
            specification API "api" {
              uses api 1, jq 1
              topic "t"
              source "https://source.test"

              get page "https://source.test/page" {
                header X-Key = secret 'api.key'
                store item
              }
            }
            """;

    // a secret in the request of a login by requests
    private static final String AUTH = """
            specification AUTH "auth" {
              uses api 1, auth 1, jq 1
              topic "t"
              source "https://source.test"

              auth session {
                post "https://source.test/token" {
                  header X-Key = secret 'auth.key'
                  body form "grant_type=password"
                  next token = jq '.access_token'
                }
                header X-Session = "Bearer ${token}"
              }

              get page "https://source.test/page" {
                auth session
                store item
              }
            }
            """;

    // a secret typed in a journey's browser
    private static final String JOURNEY = """
            specification JOURNEY "journey" {
              uses api 1, journey 1, css 1, browser 1
              topic "t"
              source "https://bank.example.no"

              journey login "/logg-inn" {
                fetch with browser()
                type css '#ssn' from secret 'journey.ssn'
                click css 'button[type=submit]'
                wait for url "/oversikt" up to 2m
                items css '.account' key css '.number' {
                  store account
                }
              }
            }
            """;

    // a secret in a crawl's sitemap
    private static final String CRAWL = """
            specification CRAWL "crawl" {
              uses api 1, crawl 1
              topic "t"
              source "https://www.example.no"

              crawl site "/" {
                within "/"
                sitemaps from robots, secret 'crawl.sitemap'
              }
            }
            """;

    private record Case(String name, Supplier<Specification> model, String place, String secret) {

        Case(String name, String text, String place, String secret) {
            this(name, () -> TextModels.read(text), place, secret);
        }
    }

    // a secret in a value of a connector's line, which a model built in code holds: dc refuses it (connector.secret),
    // and the walk finds it all the same
    private static Specification connector() {
        Specification model = TextModels.read(API);
        Line line = new Line("shelves", Map.of("shelf", List.of(new Field.Text(new Secret("connector.key")))),
                Set.of(), List.of());
        return new Specification(model.id(), model.name(), model.uses(), model.topic(), model.parameters(),
                model.source(), model.logins(), Map.of("books", new Connector("books", "catalog", null,
                List.of(line))), "books");
    }

    // each feature's package, and where its secret is in the model
    private static final Map<String, Case> CASES = Map.of(
            MODEL + ".api", new Case("api", API, "functions[page].headers[X-Key][0]", "api.key"),
            MODEL + ".auth", new Case("auth", AUTH, "logins[0].requests[0].headers[X-Key][0]", "auth.key"),
            MODEL + ".journey", new Case("journey", JOURNEY, "functions[login].browserSteps[0].secret", "journey.ssn"),
            MODEL + ".crawl", new Case("crawl", CRAWL, "functions[site].sitemaps[1].url", "crawl.sitemap"),
            MODEL + ".connector", new Case("connector", SecretPlacesTest::connector,
                    "functions[books].lines[0].fields[shelf][0].value", "connector.key"));

    @Test
    void aSecretIsFoundInTheRecordsOfEachFeature() {
        for (Map.Entry<String, Case> each : CASES.entrySet()) {
            Case feature = each.getValue();
            Specification model = feature.model().get();
            assertTrue(packagesOf(model).contains(each.getKey()),
                    feature.name() + ": the text has a record of the package " + each.getKey());
            assertEquals(List.of(new SecretPlaces.Place(feature.place(), feature.secret())),
                    SecretPlaces.of(model), feature.name());
        }
    }

    @Test
    void everyPackageOfTheModelWithRecordsHasACaseHere() throws IOException {
        Set<String> packages = recordPackages();
        assertTrue(packages.containsAll(CASES.keySet()), "the packages of the cases have records: " + packages);
        assertTrue(packages.contains(MODEL), "the root has records: " + packages);
        packages.remove(MODEL);
        assertEquals(new TreeSet<>(CASES.keySet()), packages,
                "a package of the model with records that no case here puts a secret in: add a case");
    }

    // the packages of the records of the model, read from the module itself
    private static Set<String> recordPackages() throws IOException {
        Set<String> packages = new TreeSet<>();
        Module module = Specification.class.getModule();
        try (ModuleReader reader = module.getLayer().configuration().findModule(module.getName()).orElseThrow()
                .reference().open(); Stream<String> names = reader.list()) {
            for (String resource : names.filter(name -> name.endsWith(".class")
                    && !name.endsWith("module-info.class") && !name.endsWith("package-info.class")).toList()) {
                String name = resource.substring(0, resource.length() - ".class".length()).replace('/', '.');
                String packageName = name.substring(0, name.lastIndexOf('.'));
                if (!packageName.equals(MODEL) && !packageName.startsWith(MODEL + ".")) {
                    continue;
                }
                try {
                    if (Class.forName(name, false, Specification.class.getClassLoader()).isRecord()) {
                        packages.add(packageName);
                    }
                } catch (ClassNotFoundException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        return packages;
    }

    // the packages of the records a model is made of, by its own walk of the components
    private static Set<String> packagesOf(Object model) {
        Set<String> packages = new TreeSet<>();
        collect(model, packages);
        return packages;
    }

    private static void collect(Object node, Set<String> packages) {
        switch (node) {
            case null -> {
                // nothing here
            }
            case Map<?, ?> map -> map.values().forEach(value -> collect(value, packages));
            case Collection<?> list -> new ArrayList<>(list).forEach(value -> collect(value, packages));
            case Record part -> {
                packages.add(part.getClass().getPackageName());
                for (RecordComponent component : part.getClass().getRecordComponents()) {
                    try {
                        collect(component.getAccessor().invoke(part), packages);
                    } catch (ReflectiveOperationException e) {
                        throw new IllegalStateException(e);
                    }
                }
            }
            default -> {
                // a text, a number or a constant
            }
        }
    }
}
