package io.descoped.dc.dsl.model;

import io.descoped.dc.api.draft.ApiOutline;
import io.descoped.dc.api.draft.Changes;
import io.descoped.dc.api.draft.Found;
import io.descoped.dc.api.draft.ItemShape;
import io.descoped.dc.api.draft.LoginOption;
import io.descoped.dc.api.draft.Paging;
import io.descoped.dc.api.draft.Resource;
import io.descoped.dc.api.model.Secret;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.ModelChecks;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.dsl.BuiltIn;
import io.descoped.dc.dsl.model.draft.Draft;
import io.descoped.dc.dsl.model.draft.DraftChoices;
import io.descoped.dc.dsl.model.draft.DraftCodes;
import io.descoped.dc.dsl.model.draft.SpecificationDrafts;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Drafts of outlines written for the test, held as golden files in {@code src/test/resources/drafts}: a resource
 * tracked by a delta link with a version, and every login and paging the generator writes.
 */
class SpecificationDraftsTest {

    @Test
    void aTrackedResourceWithAVersionAndALogin() {
        Resource orders = new Resource("orders", "/orders", List.of(),
                new ItemShape("order", List.of("value"), List.of(List.of("id")), Found.DECLARED, List.of("eTag"),
                        Found.DECLARED, List.of("@removed")),
                new Paging.NextLink(List.of("@nextLink"), Found.DECLARED), null,
                new Changes.DeltaLink(List.of("@deltaLink"), "odata.track-changes", "/orders", Found.DECLARED),
                List.of(new ApiOutline.QueryOption("$select", false, List.of(), null)), List.of("lines", "customer"),
                List.of("shop"), List.of("A sentence of the reader's own."));
        ApiOutline outline = new ApiOutline("example.shop", "OData 4.01", "https://shop.example.test/odata/",
                List.of(), List.of(orders), List.of(new LoginOption.ClientCredentials("shop",
                "https://login.example.test", null, List.of("orders.read"))), List.of());
        Draft draft = SpecificationDrafts.draft(outline, new DraftChoices("SHOP-ORDERS", null));
        assertEquals(List.of(), draft.codes());
        assertGolden(draft, "tracked-orders");
    }

    @Test
    void everyPagingAndLogin() {
        ItemShape item = new ItemShape("entry", List.of("data"), List.of(List.of("a"), List.of("b", "c")),
                Found.BY_NAME, null, null, null);
        List<Resource> resources = List.of(
                resource("cursored", "/cursored", item, new Paging.Cursor("after", List.of("next"), Found.BY_NAME)),
                resource("offset", "/offset", item, new Paging.Offset("skip", Found.BY_NAME)),
                resource("numbered", "/numbered", item, new Paging.PageNumber("page", 1, Found.BY_NAME)),
                resource("linked", "/linked", item, new Paging.LinkHeader()),
                resource("once", "/once/{id}", item, new Paging.NoPaging()));
        ApiOutline outline = new ApiOutline("example.api", "OpenAPI 3.1.0", null,
                List.of(new ApiOutline.ServerVariable("region", "eu", List.of("eu", "us"))), resources, List.of(
                new LoginOption.ClientCredentials("machine", null, "https://login.example.test/token", List.of()),
                new LoginOption.PersonLogin("person", "authorization code"),
                new LoginOption.ApiKey("key", "header", "X-Key"),
                new LoginOption.HttpAuth("basic", "basic"),
                new LoginOption.MutualTls("tls")), List.of());
        Draft draft = SpecificationDrafts.draft(outline, new DraftChoices("EVERY-PAGING", "every-paging"));
        assertEquals(List.of(DraftCodes.NO_SERVICE, DraftCodes.NO_ISSUER, DraftCodes.LOGIN_NOT_WRITTEN,
                DraftCodes.RENAMED, DraftCodes.NO_VERSION, DraftCodes.NO_VERSION, DraftCodes.NO_PAGE_SIZE, DraftCodes.NO_VERSION,
                DraftCodes.NO_VERSION, DraftCodes.LINK_HEADER, DraftCodes.NO_VERSION, DraftCodes.NO_PAGING),
                draft.codes());
        assertGolden(draft, "every-paging");
    }

    @Test
    void anOutlineWithoutAResourceOrAnIdThatIsNoNameIsRefused() {
        ApiOutline empty = new ApiOutline("t", "OData 4.0", null, List.of(), List.of(), List.of(), List.of());
        DraftChoices named = new DraftChoices("A", null);
        assertThrows(IllegalArgumentException.class, () -> SpecificationDrafts.draft(empty, named));
        ApiOutline one = new ApiOutline("t", "OData 4.0", null, List.of(), List.of(resource("r", "/r",
                new ItemShape("r", List.of(), List.of(), Found.BY_NAME, null, null, null), new Paging.NoPaging())),
                List.of(), List.of());
        DraftChoices noName = new DraftChoices("a b", null);
        assertThrows(IllegalArgumentException.class, () -> SpecificationDrafts.draft(one, noName));
    }

    @Test
    void aParameterOfAPathNeverReadsTheSecretOfALogin() {
        ItemShape item = new ItemShape("item", List.of(), List.of(List.of("id")), Found.DECLARED, List.of("v"),
                Found.DECLARED, null);
        Resource items = new Resource("items", "/items/{api_key}", List.of("api_key"), item, new Paging.NoPaging(),
                null, new Changes.NoChanges(), List.of(), List.of(), List.of("api_key"), List.of());
        ApiOutline outline = new ApiOutline("t", "OpenAPI 3.1.0", "https://api.example.test", List.of(),
                List.of(items), List.of(new LoginOption.ApiKey("api_key", "header", "X-Api-Key")), List.of());

        Draft draft = SpecificationDrafts.draft(outline, new DraftChoices("ITEMS", null));

        Specification model = draft.specification();
        assertEquals(new Secret("api_key"), model.parameters().get("api_key"));
        assertEquals(new Template("api_key-2"), model.parameters().get("api_key-2"));
        assertEquals(new Template("/items/${api_key-2}"), ((Request) model.functions().get("items")).url());
        assertTrue(draft.codes().contains(DraftCodes.RENAMED), draft.codes()::toString);
        assertPrints(draft);
    }

    @Test
    void twoParametersOfPathsTheDraftWouldNameAlikeAreTwo() {
        ItemShape item = new ItemShape("item", List.of(), List.of(List.of("id")), Found.DECLARED, List.of("v"),
                Found.DECLARED, null);
        Resource dotted = new Resource("dotted", "/dotted/{a.b}", List.of("a.b"), item, new Paging.NoPaging(), null,
                new Changes.NoChanges(), List.of(), List.of(), List.of(), List.of());
        Resource dashed = new Resource("dashed", "/dashed/{a-b}/and/{a.b}", List.of("a-b", "a.b"), item,
                new Paging.NoPaging(), null, new Changes.NoChanges(), List.of(), List.of(), List.of(), List.of());
        ApiOutline outline = new ApiOutline("t", "OpenAPI 3.1.0", "https://api.example.test", List.of(),
                List.of(dotted, dashed), List.of(new LoginOption.MutualTls("tls")), List.of());

        Draft draft = SpecificationDrafts.draft(outline, new DraftChoices("PATHS", null));

        Specification model = draft.specification();
        assertEquals(List.of("a-b", "a-b-2"), List.copyOf(model.parameters().keySet()));
        assertEquals(new Template("/dotted/${a-b}"), ((Request) model.functions().get("dotted")).url());
        assertEquals(new Template("/dashed/${a-b-2}/and/${a-b}"),
                ((Request) model.functions().get("dashed")).url());
        assertPrints(draft);
    }

    @Test
    void aCursorsNextLinkReadsThePathsParametersByBindings() {
        ItemShape item = new ItemShape("item", List.of(), List.of(List.of("id")), Found.DECLARED, List.of("v"),
                Found.DECLARED, null);
        Resource cursored = new Resource("cursored", "/users/{user-id}/items", List.of("user-id"), item,
                new Paging.Cursor("after", List.of("next"), Found.BY_NAME), null, new Changes.NoChanges(),
                List.of(), List.of(), List.of(), List.of());
        ApiOutline outline = new ApiOutline("t", "OpenAPI 3.1.0", "https://api.example.test/{version}", List.of(
                new ApiOutline.ServerVariable("version", "v2", List.of())), List.of(cursored),
                List.of(new LoginOption.MutualTls("tls")), List.of());

        Draft draft = SpecificationDrafts.draft(outline, new DraftChoices("CURSORED", null));

        assertEquals(List.of(), draft.codes());
        Feed feed = (Feed) draft.specification().functions().get("cursored");
        assertEquals(new LanguageQuery("jq", "if .next then \"/\" + ($version | tostring) + \"/users/\""
                + " + ($user_id | tostring) + \"/items?after=\" + (.next | @uri) else null end", null,
                Map.of("version", "version", "user_id", "user-id")), feed.next().query());
        assertPrints(draft);
    }

    // the outline admits a no-break space, a thin space and a private-use character, which a comment cannot show
    @Test
    void anOutlineTextThatDoesNotShowIsWrittenAsItsCodeInANote() {
        ItemShape item = new ItemShape("item", List.of(), List.of(List.of("id")), Found.DECLARED, List.of("v"),
                Found.DECLARED, null);
        Resource orders = new Resource("orders", "/orders", List.of(), item,
                new Paging.Offset("skip", Found.BY_NAME), null,
                new Changes.NoChanges(), List.of(new ApiOutline.QueryOption("status", false,
                        List.of("open", "on hold", "thin space", "privateuse"), null)),
                List.of(), List.of(), List.of());
        ApiOutline outline = new ApiOutline("t", "OpenAPI 3.1.0", "https://api.example.test/{region}", List.of(
                new ApiOutline.ServerVariable("region", "eu west", List.of("eu west", "us"))),
                List.of(orders), List.of(new LoginOption.MutualTls("tls")), List.of());

        Draft draft = SpecificationDrafts.draft(outline, new DraftChoices("NOTES", null));

        assertPrints(draft);
        PrintResult printed = SpecificationPrinter.print(draft.specification(), BuiltIn.LANGUAGE, draft.notes());
        assertTrue(printed.text().contains("onU+00A0hold"), printed.text());
    }

    // a parameter of the draft is never named key or as a setting of a task, and never as the paging value of a feed
    @Test
    void aParameterIsNeverNamedAsTheModelReservesOrAsAFeedsPagingValue() {
        ItemShape item = new ItemShape("item", List.of(), List.of(List.of("id")), Found.DECLARED, List.of("v"),
                Found.DECLARED, null);
        List<Resource> resources = List.of(
                new Resource("users", "/users", List.of(), item, new Paging.NextLink(List.of("next"), Found.BY_NAME),
                        null, new Changes.NoChanges(), List.of(), List.of(), List.of(), List.of()),
                new Resource("numbered", "/numbered", List.of(), item, new Paging.PageNumber("page", 1, Found.BY_NAME),
                        null, new Changes.NoChanges(), List.of(), List.of(), List.of(), List.of()),
                pathed("settings", "/settings/{key}/items", "key"),
                pathed("limits", "/limits/{limit}/items", "limit"),
                pathed("links", "/links/{link}/items", "link"),
                pathed("pages", "/pages/{page}/items", "page"));
        ApiOutline outline = new ApiOutline("t", "OpenAPI 3.1.0", "https://api.example.test", List.of(), resources,
                List.of(new LoginOption.ApiKey("key", "header", "X-Api-Key")), List.of());

        Draft draft = SpecificationDrafts.draft(outline, new DraftChoices("RESERVED", null));

        assertEquals(List.of(), ModelChecks.check(draft.specification()).stream().filter(Diagnostic::isError)
                .toList());
        assertTrue(draft.codes().contains(DraftCodes.RENAMED), draft.codes()::toString);
        assertPrints(draft);
    }

    private static Resource pathed(String name, String path, String parameter) {
        ItemShape item = new ItemShape("item", List.of(), List.of(List.of("id")), Found.DECLARED, List.of("v"),
                Found.DECLARED, null);
        return new Resource(name, path, List.of(parameter), item, new Paging.NoPaging(), null,
                new Changes.NoChanges(), List.of(), List.of(), List.of(), List.of());
    }

    private static void assertPrints(Draft draft) {
        PrintResult printed = SpecificationPrinter.print(draft.specification(), BuiltIn.LANGUAGE, draft.notes());
        assertEquals(List.of(), printed.diagnostics());
        Printed.assertReadsBack(draft.specification(), printed.text(), draft.specification().id());
    }

    private static Resource resource(String name, String path, ItemShape items, Paging paging) {
        List<String> parameters = path.contains("{id}") ? List.of("id") : List.of();
        return new Resource(name, path, parameters, items, paging, null, new Changes.NoChanges(), List.of(),
                List.of(), List.of("machine", "key", "basic", "tls"), List.of());
    }

    private static void assertGolden(Draft draft, String name) {
        PrintResult printed = SpecificationPrinter.print(draft.specification(), BuiltIn.LANGUAGE, draft.notes());
        assertEquals(List.of(), printed.diagnostics());
        Printed.assertReadsBack(draft.specification(), printed.text(), name);
        Texts.assertGolden(printed.text(), Texts.RESOURCES.resolve("drafts").resolve(name + ".dc"));
    }
}
