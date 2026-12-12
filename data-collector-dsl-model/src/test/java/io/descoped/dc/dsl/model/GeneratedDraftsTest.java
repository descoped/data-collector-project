package io.descoped.dc.dsl.model;

import io.descoped.dc.api.draft.ApiOutline;
import io.descoped.dc.api.draft.Changes;
import io.descoped.dc.api.draft.Found;
import io.descoped.dc.api.draft.ItemShape;
import io.descoped.dc.api.draft.LoginOption;
import io.descoped.dc.api.draft.Paging;
import io.descoped.dc.api.draft.Resource;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.ModelChecks;
import io.descoped.dc.dsl.BuiltIn;
import io.descoped.dc.dsl.model.draft.Draft;
import io.descoped.dc.dsl.model.draft.DraftChoices;
import io.descoped.dc.dsl.model.draft.DraftCodes;
import io.descoped.dc.dsl.model.draft.SpecificationDrafts;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Made-up outlines of API documents: from a seed, {@value #CASES} outlines that combine every paging, changes or none,
 * keys of one field, of more, or none, a version or none, every login, names that are not names of the language, a
 * service named or not, and each draft must print with its notes and no diagnostic, read back to its model, pass the
 * checks of the model ({@link ModelChecks}), and warn exactly what its outline implies. A case that breaks one is
 * printed with its seed and number and its text: {@code -Ddraft.seed=... -Ddraft.case=...} runs it again alone,
 * {@code -Ddraft.cases=...} runs more.
 */
class GeneratedDraftsTest {

    private static final int CASES = 200;
    private static final List<String> NAMES = List.of("users", "orders", "line items", "2nd-list", "pages", "drives",
            "events", "a.b");
    private static final List<String> FIELDS = List.of("id", "eTag", "@odata.etag", "version", "number", "name",
            "it's", "a\"b");

    @Test
    void madeUpOutlinesDraftPrintAndReadBack() {
        long seed = Long.getLong("draft.seed", 1);
        Integer only = Integer.getInteger("draft.case");
        int cases = Integer.getInteger("draft.cases", CASES);
        List<String> failures = new ArrayList<>();
        int drafted = 0;
        for (int number = 0; number < cases; number++) {
            if (only != null && only != number) {
                continue;
            }
            Random random = new Random(seed * 1_000_003L + number);
            ApiOutline outline = outline(random);
            String context = "-Ddraft.seed=" + seed + " -Ddraft.case=" + number;
            try {
                Draft draft = SpecificationDrafts.draft(outline, new DraftChoices("CASE-" + number,
                        random.nextBoolean() ? null : "topic-" + number));
                PrintResult printed = SpecificationPrinter.print(draft.specification(), BuiltIn.LANGUAGE,
                        draft.notes());
                if (printed.hasErrors()) {
                    failures.add(context + ": does not print: " + Printed.diagnostics(printed.diagnostics()));
                    continue;
                }
                Printed.assertReadsBack(draft.specification(), printed.text(), context);
                List<Diagnostic> checked = ModelChecks.check(draft.specification()).stream()
                        .filter(Diagnostic::isError).toList();
                if (!checked.isEmpty()) {
                    failures.add(context + ": the model's checks: " + checked + "\n" + printed.text());
                    continue;
                }
                Set<String> codes = new TreeSet<>(draft.codes());
                Set<String> implied = implied(outline);
                if (!codes.equals(implied)) {
                    failures.add(context + ": warns " + codes + ", the outline implies " + implied + "\n"
                            + printed.text());
                    continue;
                }
                drafted++;
            } catch (RuntimeException | AssertionError e) {
                failures.add(context + ": " + e);
            }
        }
        assertEquals(List.of(), failures);
        assertEquals(only == null ? cases : 1, drafted);
    }

    // the warnings an outline implies, worked out from the outline alone
    static Set<String> implied(ApiOutline outline) {
        Set<String> codes = new TreeSet<>();
        if (outline.serviceRoot() == null) {
            codes.add(DraftCodes.NO_SERVICE);
        }
        boolean runs = false;
        for (LoginOption login : outline.logins()) {
            switch (login) {
                case LoginOption.ClientCredentials credentials -> {
                    runs = true;
                    if (credentials.issuer() == null) {
                        codes.add(DraftCodes.NO_ISSUER);
                    }
                }
                case LoginOption.PersonLogin _ -> codes.add(DraftCodes.LOGIN_NOT_WRITTEN);
                case LoginOption.ApiKey key -> {
                    if (key.in().equals("header")) {
                        runs = true;
                        // a key in a header is read from a secret parameter of the login's name
                        if (!isName(key.name())) {
                            codes.add(DraftCodes.RENAMED);
                        }
                    } else {
                        codes.add(DraftCodes.LOGIN_NOT_WRITTEN);
                    }
                }
                case LoginOption.HttpAuth http -> {
                    if (http.scheme().equals("bearer") || http.scheme().equals("basic")) {
                        runs = true;
                        if (!isName(http.name())) {
                            codes.add(DraftCodes.RENAMED);
                        }
                    } else {
                        codes.add(DraftCodes.LOGIN_NOT_WRITTEN);
                    }
                }
                case LoginOption.MutualTls _ -> runs = true;
            }
        }
        if (!runs) {
            codes.add(DraftCodes.NO_LOGIN);
        }
        for (Resource resource : outline.resources()) {
            if (!isName(resource.name()) || !isName(resource.items().name())
                    || !resource.parameters().stream().allMatch(GeneratedDraftsTest::isName)) {
                codes.add(DraftCodes.RENAMED);
            }
            if (resource.changes() instanceof Changes.DeltaLink && !(resource.paging() instanceof Paging.NextLink)) {
                codes.add(DraftCodes.NO_DELTA);
            }
            if (resource.items().key().isEmpty()) {
                codes.add(DraftCodes.NO_KEY);
            }
            if (resource.items().version() == null) {
                codes.add(DraftCodes.NO_VERSION);
            }
            switch (resource.paging()) {
                case Paging.LinkHeader _ -> codes.add(DraftCodes.LINK_HEADER);
                case Paging.NoPaging _ -> codes.add(DraftCodes.NO_PAGING);
                case Paging.Offset _ when resource.pageSize() == null -> codes.add(DraftCodes.NO_PAGE_SIZE);
                case Paging.Cursor _ when !resource.parameters().isEmpty() -> codes.add(DraftCodes.NEXT_DROPS_PATH);
                default -> {
                    // a paging that warns of nothing
                }
            }
        }
        return codes;
    }

    static boolean isName(String text) {
        return text.matches("[A-Za-z_][A-Za-z0-9_-]*");
    }

    static ApiOutline outline(Random random) {
        List<LoginOption> logins = new ArrayList<>();
        List<LoginOption> all = List.of(
                new LoginOption.ClientCredentials("oauth", random.nextBoolean() ? "https://login.example.test/t"
                        : null, "https://login.example.test/t/token", random.nextBoolean() ? List.of()
                        : List.of("https://api.example.test/.default")),
                new LoginOption.PersonLogin("signIn", random.nextBoolean() ? "authorization code" : "password"),
                new LoginOption.ApiKey("api key", random.nextBoolean() ? "header" : "query", "X-Api-Key"),
                new LoginOption.HttpAuth("http", List.of("bearer", "basic", "digest").get(random.nextInt(3))),
                new LoginOption.MutualTls("tls"));
        for (LoginOption login : all) {
            if (random.nextInt(4) == 0) {
                logins.add(login);
            }
        }
        List<String> loginNames = logins.stream().map(LoginOption::name).toList();
        List<Resource> resources = new ArrayList<>();
        int count = 1 + random.nextInt(3);
        for (int i = 0; i < count; i++) {
            resources.add(resource(random, loginNames));
        }
        List<ApiOutline.ServerVariable> variables = random.nextInt(4) == 0
                ? List.of(new ApiOutline.ServerVariable("region", "eu", List.of("eu", "us"))) : List.of();
        String root = switch (random.nextInt(3)) {
            case 0 -> null;
            case 1 -> "https://api.example.test";
            default -> "https://api.example.test/v1/";
        };
        return new ApiOutline("example.service", "OData 4.0", root, variables, resources, logins,
                random.nextBoolean() ? List.of() : List.of("A note of the reader's own."));
    }

    private static Resource resource(Random random, List<String> logins) {
        String name = pick(random, NAMES);
        List<String> parameters = new ArrayList<>();
        StringBuilder path = new StringBuilder("/" + name.replace(' ', '-'));
        for (int p = random.nextInt(3); p > 0; p--) {
            String parameter = random.nextBoolean() ? "id" + p : "the id" + p;
            parameters.add(parameter);
            path.append("/{").append(parameter).append("}/items");
        }
        List<List<String>> key = new ArrayList<>();
        for (int k = random.nextInt(3); k > 0; k--) {
            key.add(random.nextBoolean() ? List.of(pick(random, FIELDS)) : List.of("key", pick(random, FIELDS)));
        }
        List<String> version = random.nextBoolean() ? null
                : random.nextBoolean() ? List.of("eTag") : List.of("version", "number");
        ItemShape items = new ItemShape(random.nextBoolean() ? "item" : "line item",
                switch (random.nextInt(3)) {
                    case 0 -> List.of();
                    case 1 -> List.of("value");
                    default -> List.of("data", "items");
                }, key, random.nextBoolean() ? Found.DECLARED : Found.BY_NAME, version,
                version == null ? null : Found.BY_NAME, random.nextBoolean() ? List.of("@removed") : null);
        Found found = random.nextBoolean() ? Found.DECLARED : Found.BY_NAME;
        Paging paging = switch (random.nextInt(6)) {
            case 0 -> new Paging.NextLink(List.of("@odata.nextLink"), found);
            case 1 -> new Paging.Cursor("cursor", List.of("meta", "next_cursor"), found);
            case 2 -> new Paging.Offset("offset", found);
            case 3 -> new Paging.PageNumber("page", random.nextInt(2), found);
            case 4 -> new Paging.LinkHeader();
            default -> new Paging.NoPaging();
        };
        ApiOutline.PageSize size = random.nextBoolean() ? null
                : new ApiOutline.PageSize("limit", 1 + random.nextInt(500), Found.DECLARED);
        Changes changes = random.nextBoolean() ? new Changes.NoChanges()
                : new Changes.DeltaLink(List.of("@odata.deltaLink"), random.nextBoolean() ? "odata.track-changes"
                : null, path.toString(), found);
        List<ApiOutline.QueryOption> unset = new ArrayList<>();
        for (int u = random.nextInt(25); u > 0; u--) {
            unset.add(new ApiOutline.QueryOption("option" + u, random.nextBoolean(),
                    random.nextBoolean() ? List.of() : List.of("a", "b"), null));
        }
        List<String> expandable = new ArrayList<>();
        for (int e = random.nextInt(25); e > 0; e--) {
            expandable.add("related" + e);
        }
        return new Resource(name, path.toString(), parameters, items, paging, size, changes, unset, expandable,
                logins, random.nextBoolean() ? List.of() : List.of("A note of the reader's own about " + name + "."));
    }

    private static String pick(Random random, List<String> from) {
        return from.get(random.nextInt(from.size()));
    }
}
