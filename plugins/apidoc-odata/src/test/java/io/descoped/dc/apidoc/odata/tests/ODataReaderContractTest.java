package io.descoped.dc.apidoc.odata.tests;

import io.descoped.dc.api.draft.ApiDocument;
import io.descoped.dc.api.draft.ApiDocumentReader;
import io.descoped.dc.testkit.draft.ApiDocumentReaderContract;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * The reader {@code odata} passes the contract of a reader of API documents: it refuses a DOCTYPE, an entity, a
 * document that is not well-formed and one of another version, without showing them, and reads an
 * {@code edmx:Reference} without fetching it.
 */
class ODataReaderContractTest extends ApiDocumentReaderContract {

    private static final String EDMX = "<edmx:Edmx Version=\"4.0\" xmlns:edmx=\"http://docs.oasis-open.org/odata/ns/edmx\">";
    private static final String SERVICE = "<edmx:DataServices><Schema Namespace=\"t\""
            + " xmlns=\"http://docs.oasis-open.org/odata/ns/edm\"><EntityType Name=\"E\"><Key><PropertyRef Name=\"id\"/>"
            + "</Key><Property Name=\"id\" Type=\"Edm.String\"/></EntityType><EntityContainer Name=\"C\">"
            + "<EntitySet Name=\"es\" EntityType=\"t.E\"/></EntityContainer></Schema></edmx:DataServices>";

    @Override
    protected ApiDocumentReader reader() {
        return OData.reader();
    }

    @Override
    protected ApiDocument document() {
        return OData.document(OData.ANNOTATED, "https://shop.example.test/odata");
    }

    @Override
    protected List<byte[]> refused(String marker) {
        return List.of(
                bytes("<?xml version=\"1.0\"?><!DOCTYPE edmx:Edmx SYSTEM \"https://dtd.example.test/" + marker
                        + ".dtd\">" + EDMX + SERVICE + "</edmx:Edmx>"),
                bytes("<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY e \"" + marker + "\">]>" + EDMX + SERVICE
                        + "<x>&e;</x></edmx:Edmx>"),
                bytes(EDMX + SERVICE + "<x>&" + marker + ";</x></edmx:Edmx>"),
                bytes(EDMX + SERVICE + "<" + marker),
                bytes(EDMX.replace("4.0", "3.0") + SERVICE.replace("\"t\"", "\"" + marker + "\"") + "</edmx:Edmx>"),
                bytes("<root>" + marker + "</root>"));
    }

    @Override
    protected byte[] referencing(String url) {
        return bytes(EDMX + "<edmx:Reference Uri=\"" + url + "\"><edmx:Include Namespace=\"Org.OData.Core.V1\""
                + " Alias=\"Core\"/></edmx:Reference>" + SERVICE + "</edmx:Edmx>");
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
