package io.descoped.dc.apidoc.odata.tests;

import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.api.draft.ApiOutline;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The drafts of the documents of the tests, held as golden files with their codes: Microsoft Graph's users by their
 * delta, a drive by its delta, and the made-up shop's orders, tracked by its annotations, and its lines, by a composite
 * key. Each draft reads back to its model and is checked as the server checks a body ({@link Drafts}).
 */
class ODataDraftsTest {

    private static final String GRAPH_SERVICE = "https://graph.microsoft.com/v1.0";
    private static final String SHOP_SERVICE = "https://shop.example.test/odata";

    @Test
    void graphsUsersByTheirDelta() throws ApiDocumentException {
        golden("graph-users", Drafts.draft(OData.reader(), OData.document(OData.GRAPH, GRAPH_SERVICE),
                List.of("/users/delta"), "GRAPH-USERS", null));
    }

    @Test
    void aDriveByItsDelta() throws ApiDocumentException {
        golden("graph-drive-delta", Drafts.draft(OData.reader(), OData.document(OData.GRAPH, GRAPH_SERVICE),
                List.of("/drives/{drive}/root/delta"), "DRIVE-DELTA", "drive-changes"));
    }

    @Test
    void theShopsOrdersTrackedByTheirAnnotations() throws ApiDocumentException {
        golden("annotated-orders", Drafts.draft(OData.reader(), OData.document(OData.ANNOTATED, SHOP_SERVICE),
                List.of("/Orders"), "SHOP-ORDERS", null));
    }

    @Test
    void theShopsLinesByACompositeKey() throws ApiDocumentException {
        golden("annotated-lines", Drafts.draft(OData.reader(), OData.document(OData.ANNOTATED, null),
                List.of("/Lines"), "SHOP-LINES", null));
    }

    @Test
    void theResourcesOfADocumentAreItsEntitySetsAndTheirDeltas() throws ApiDocumentException {
        assertEquals(List.of("/users", "/users/delta", "/drives"),
                OData.reader().resources(OData.document(OData.GRAPH, null)));
        assertEquals(List.of("/Orders", "/Lines", "/Invoices"),
                OData.reader().resources(OData.document(OData.ANNOTATED, null)));
    }

    @Test
    void theOutlineOfAnAnnotatedSet() throws ApiDocumentException {
        ApiOutline outline = OData.reader().read(OData.document(OData.ANNOTATED, SHOP_SERVICE), List.of("/Orders"));
        assertEquals("example.shop", outline.title());
        assertEquals("OData 4.01", outline.format());
        Resource orders = outline.resources().getFirst();
        assertEquals(new ItemShape("Order", List.of("value"), List.of(List.of("Id")), Found.DECLARED,
                List.of("Version"), Found.DECLARED, List.of("@removed")), orders.items());
        assertEquals(new Paging.NextLink(List.of("@nextLink"), Found.DECLARED), orders.paging());
        assertEquals(new Changes.DeltaLink(List.of("@deltaLink"), "odata.track-changes", "/Orders",
                Found.DECLARED), orders.changes());
        assertEquals(List.of("Lines"), orders.expandable());
        assertEquals(List.of("ShopLogin", "Machine"), orders.logins());
        assertEquals(List.of(new LoginOption.ClientCredentials("ShopLogin", "https://login.shop.example.test/shop",
                        null, List.of("orders.read")),
                new LoginOption.ClientCredentials("Machine", null, "https://login.shop.example.test/shop/token",
                        List.of())), outline.logins());
        assertFalse(outline.toString().contains("which no draft quotes"), "a description is never read");
    }

    @Test
    void graphsDeltaIsAConventionAndItsVersionANameThatSuggestsOne() throws ApiDocumentException {
        Resource drive = OData.reader().read(OData.document(OData.GRAPH, GRAPH_SERVICE),
                List.of("/drives/{drive}/root/delta")).resources().getFirst();
        assertEquals("root-delta", drive.name());
        assertEquals(List.of("drive"), drive.parameters());
        assertEquals(new ItemShape("driveItem", List.of("value"), List.of(List.of("id")), Found.DECLARED,
                List.of("eTag"), Found.BY_NAME, List.of("@removed")), drive.items());
        assertEquals(new Changes.DeltaLink(List.of("@odata.deltaLink"), null, "/drives/{drive}/root/delta",
                Found.BY_NAME), drive.changes());
        Resource users = OData.reader().read(OData.document(OData.GRAPH, GRAPH_SERVICE), List.of("/users"))
                .resources().getFirst();
        assertInstanceOf(Changes.NoChanges.class, users.changes());
        assertTrue(users.notes().stream().anyMatch(note -> note.contains("/users/delta")), users.notes()::toString);
    }

    @Test
    void aPathTheDocumentDoesNotResolveIsRefused() {
        for (String path : List.of("users", "/groups", "/users/{id}", "/users/{id}/nothing", "/users/delta/more",
                "/drives/{drive}/root")) {
            assertThrows(ApiDocumentException.class, () -> OData.reader().read(OData.document(OData.GRAPH, null),
                    List.of(path)), path);
        }
    }

    private static void golden(String name, Drafts.Drafted drafted) {
        Drafts.assertGolden(drafted, OData.GOLDEN.resolve(name + ".dc"));
    }
}
