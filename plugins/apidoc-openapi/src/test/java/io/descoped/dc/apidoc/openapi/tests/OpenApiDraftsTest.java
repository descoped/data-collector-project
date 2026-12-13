package io.descoped.dc.apidoc.openapi.tests;

import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.api.draft.ApiOutline;
import io.descoped.dc.api.draft.ApiOutline.PageSize;
import io.descoped.dc.api.draft.ApiOutline.QueryOption;
import io.descoped.dc.api.draft.ApiOutline.ServerVariable;
import io.descoped.dc.api.draft.Changes;
import io.descoped.dc.api.draft.Found;
import io.descoped.dc.api.draft.ItemShape;
import io.descoped.dc.api.draft.LoginOption;
import io.descoped.dc.api.draft.Paging;
import io.descoped.dc.api.draft.Resource;
import io.descoped.dc.testkit.draft.Drafts;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The drafts of the documents of the tests, held as golden files with their codes: the pages of the document made in
 * the shape of a wiki's REST API v2, the help desk's tickets by a cursor from its first server, and the help desk's
 * other resources in one draft, one for each way of paging and each kind of login. Each draft reads back to its
 * model and is checked as the server checks a body ({@link Drafts}). The outlines say how the reader knows what it
 * found.
 */
class OpenApiDraftsTest {

    private static final String DESCRIPTION = "no draft quotes";
    private static final List<String> HELPDESK = List.of("/tickets/{ticket}/comments", "/agents", "/groups",
            "/events", "/macros", "/views", "/ticket-fields");

    @Test
    void thePagesOfTheWikiShapedDocument() throws ApiDocumentException {
        golden("confluence-pages", Drafts.draft(OpenApi.reader(), OpenApi.document(OpenApi.CONFLUENCE, null),
                List.of("/pages"), "CONFLUENCE-V2", null));
    }

    @Test
    void theHelpDesksTicketsByACursor() throws ApiDocumentException {
        golden("helpdesk-tickets", Drafts.draft(OpenApi.reader(), OpenApi.document(OpenApi.HELPDESK, null),
                List.of("/tickets"), "HELPDESK-TICKETS", null));
    }

    @Test
    void theHelpDesksOtherResources() throws ApiDocumentException {
        golden("helpdesk-others", Drafts.draft(OpenApi.reader(), OpenApi.document(OpenApi.HELPDESK,
                "https://helpdesk.example.test/api/v1"), HELPDESK, "HELPDESK", "helpdesk"));
    }

    @Test
    void theResourcesAreThePathsWhoseGetAnswersAList() throws ApiDocumentException {
        assertEquals(List.of("/pages", "/spaces", "/spaces/{id}/pages"),
                OpenApi.reader().resources(OpenApi.document(OpenApi.CONFLUENCE, null)));
        assertEquals(List.of("/tickets", "/tickets/{ticket}/comments", "/agents", "/groups", "/events", "/macros",
                "/views", "/ticket-fields"), OpenApi.reader().resources(OpenApi.document(OpenApi.HELPDESK, null)));
    }

    @Test
    void theOutlineOfThePages() throws ApiDocumentException {
        ApiOutline outline = OpenApi.reader().read(OpenApi.document(OpenApi.CONFLUENCE, null), List.of("/pages"));
        assertEquals("Confluence-shaped REST API v2", outline.title());
        assertEquals("OpenAPI 3.0.3", outline.format());
        assertEquals("https://{your-domain}/wiki/api/v2", outline.serviceRoot());
        assertEquals(List.of(new ServerVariable("your-domain", "your-domain", List.of())), outline.variables());
        assertEquals(List.of(new LoginOption.HttpAuth("basicAuth", "basic"),
                new LoginOption.PersonLogin("oAuthDefinitions", "authorization code")), outline.logins());
        Resource pages = outline.resources().getFirst();
        assertEquals("pages", pages.name());
        assertEquals(new ItemShape("page", List.of("results"), List.of(List.of("id")), Found.BY_NAME,
                List.of("version", "number"), Found.BY_NAME, null), pages.items());
        assertEquals(new Paging.NextLink(List.of("_links", "next"), Found.BY_NAME), pages.paging());
        assertEquals(new PageSize("limit", 250, Found.DECLARED), pages.pageSize());
        assertInstanceOf(Changes.NoChanges.class, pages.changes());
        assertEquals(List.of("id", "space-id", "sort", "status", "title", "body-format"),
                pages.unset().stream().map(QueryOption::name).toList());
        assertEquals(new QueryOption("status", false, List.of("current", "archived", "deleted", "trashed"), null),
                pages.unset().get(3));
        assertEquals(List.of("basicAuth", "oAuthDefinitions"), pages.logins());
        assertTrue(pages.notes().stream().anyMatch(note -> note.contains("Link header")), pages.notes()::toString);
        assertFalse(outline.toString().contains(DESCRIPTION), "a description is never read");
    }

    @Test
    void howTheReaderKnowsEachPaging() throws ApiDocumentException {
        ApiOutline outline = OpenApi.reader().read(OpenApi.document(OpenApi.HELPDESK, null),
                List.of("/tickets", "/agents", "/groups", "/events", "/macros", "/views", "/ticket-fields"));
        List<Paging> pagings = outline.resources().stream().map(Resource::paging).toList();
        assertEquals(List.of(new Paging.Cursor("cursor", List.of("meta", "next_cursor"), Found.BY_NAME),
                new Paging.Offset("offset", Found.BY_NAME), new Paging.PageNumber("page", 1, Found.BY_NAME),
                new Paging.LinkHeader(), new Paging.NextLink(List.of("paging", "following"), Found.DECLARED),
                new Paging.NextLink(List.of("nextLink"), Found.DECLARED), new Paging.NoPaging()), pagings);
        assertEquals(List.of(List.of("data"), List.of("agents"), List.of(), List.of(), List.of("macros"),
                List.of("value"), List.of()), outline.resources().stream().map(each -> each.items().split()).toList());
        assertFalse(outline.toString().contains(DESCRIPTION), "a description is never read");
    }

    @Test
    void theKeyAndTheVersionAreChosenByTheirNames() throws ApiDocumentException {
        ApiOutline outline = OpenApi.reader().read(OpenApi.document(OpenApi.HELPDESK, null),
                List.of("/tickets", "/agents", "/events", "/views", "/ticket-fields"));
        assertEquals(List.of(
                        new ItemShape("ticket", List.of("data"), List.of(List.of("id")), Found.BY_NAME,
                                List.of("version"), Found.BY_NAME, null),
                        new ItemShape("agent", List.of("agents"), List.of(List.of("id")), Found.BY_NAME,
                                List.of("etag"), Found.BY_NAME, null),
                        new ItemShape("event", List.of(), List.of(List.of("uuid")), Found.BY_NAME, null, null, null),
                        new ItemShape("view", List.of("value"), List.of(List.of("id")), Found.BY_NAME,
                                List.of("version", "number"), Found.BY_NAME, null),
                        new ItemShape("ticket-field", List.of(), List.of(List.of("key")), Found.BY_NAME, null, null,
                                null)),
                outline.resources().stream().map(Resource::items).toList());
    }

    @Test
    void theLoginsAreTheSchemesTheResourcesRequire() throws ApiDocumentException {
        ApiOutline outline = OpenApi.reader().read(OpenApi.document(OpenApi.HELPDESK, null),
                List.of("/tickets", "/agents", "/groups", "/events", "/macros", "/views"));
        assertEquals(List.of(
                new LoginOption.ClientCredentials("oidc", "https://login.helpdesk.example.test/tenant", null,
                        List.of("tickets.read")),
                new LoginOption.ApiKey("apiKey", "header", "X-Api-Key"),
                new LoginOption.ClientCredentials("machine", null, "https://login.helpdesk.example.test/oauth/token",
                        List.of("groups.read")),
                new LoginOption.HttpAuth("bearer", "bearer"),
                new LoginOption.ApiKey("queryKey", "query", "api_key"),
                new LoginOption.MutualTls("mtls"),
                new LoginOption.HttpAuth("basic", "basic")), outline.logins());
        assertEquals(List.of("https://{tenant}.helpdesk.example.test/api/v1"), List.of(outline.serviceRoot()));
        assertEquals(List.of(new ServerVariable("tenant", "demo", List.of("demo", "eu", "us"))), outline.variables());
        assertTrue(outline.notes().stream().anyMatch(note -> note.contains("which grant a machine may use")),
                outline.notes()::toString);
    }

    private static void golden(String name, Drafts.Drafted drafted) {
        Drafts.assertGolden(drafted, OpenApi.GOLDEN.resolve(name + ".dc"));
    }
}
