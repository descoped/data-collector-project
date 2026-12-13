package io.descoped.dc.apidoc.openapi.tests;

import io.descoped.dc.api.draft.ApiDocument;
import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.api.draft.ApiOutline;
import io.descoped.dc.api.draft.LoginOption;
import io.descoped.dc.api.draft.Resource;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The logins of made-up documents: the requirements of an operation and of the resources a person chose merged into
 * one login of each scheme with every scope they name; a scheme the reader cannot write, or one the document does not
 * define, left out, the first with a note; an OpenID Connect URL that is not an https issuer's discovery URL, which
 * gives no issuer; a person's grant; the document's own requirement, and an operation's empty one, which requires
 * none; and a document that requires no scheme anywhere, whose draft takes every scheme it defines.
 */
class OpenApiLoginsTest {

    private static final String LISTING = """
                  responses:
                    '200':
                      description: d
                      content:
                        application/json:
                          schema: {type: array, items: {type: object, properties: {id: {type: string}}}}
            """;
    private static final String SCHEME = "Security scheme ";
    private static final String CANNOT = " is not one the reader can write: write its login.";

    @Test
    void theRequirementsMergeAndWhatTheReaderCannotWriteIsANote() throws ApiDocumentException {
        ApiDocument document = OpenApi.text("""
                openapi: 3.1.0
                info: {title: Logins, version: '1'}
                components:
                  securitySchemes:
                    machine:
                      type: oauth2
                      flows:
                        clientCredentials:
                          tokenUrl: https://login.example.test/token
                          scopes: {a.read: a, b.read: b, c.read: c}
                    elsewhere:
                      type: openIdConnect
                      openIdConnectUrl: http://login.example.test/.well-known/openid-configuration
                    digest: {type: http}
                    signed: {type: x-signature}
                    keyless: {type: apiKey, in: header}
                    flowless: {type: oauth2}
                    device: {type: oauth2, flows: {deviceAuthorization: {tokenUrl: 'https://login.example.test/d'}}}
                    person: {type: oauth2, flows: {password: {tokenUrl: 'https://login.example.test/token'}}}
                paths:
                  /a:
                    get:
                      security:
                        - {machine: [a.read]}
                        - {machine: [b.read, a.read]}
                        - {elsewhere: all}
                """ + LISTING + """
                  /b:
                    get:
                      security:
                        - {machine: [c.read], digest: [], signed: []}
                        - {keyless: [], flowless: [], device: [], undefined: []}
                        - {person: []}
                """ + LISTING);
        ApiOutline outline = OpenApi.reader().read(document, List.of("/a", "/b"));
        assertEquals(List.of(
                new LoginOption.ClientCredentials("machine", null, "https://login.example.test/token",
                        List.of("a.read", "b.read", "c.read")),
                new LoginOption.ClientCredentials("elsewhere", null, null, List.of()),
                new LoginOption.PersonLogin("person", "password")), outline.logins());
        assertEquals(List.of("machine", "elsewhere"), outline.resources().get(0).logins());
        // a resource names the logins of the outline only
        assertEquals(List.of("machine", "person"), outline.resources().get(1).logins());
        List<String> notes = outline.notes();
        assertTrue(notes.contains(SCHEME + "elsewhere: its OpenID Connect URL is not an https issuer's discovery"
                + " URL, so the draft has no issuer."), notes::toString);
        for (String name : List.of("digest", "signed", "keyless", "flowless", "device")) {
            assertTrue(notes.contains(SCHEME + name + CANNOT), notes::toString);
        }
        assertTrue(notes.stream().noneMatch(note -> note.contains("undefined")), notes::toString);
        assertTrue(notes.stream().noneMatch(note -> note.contains("requires no security scheme")), notes::toString);
    }

    @Test
    void theDocumentsRequirementHoldsWhereAnOperationSaysNone() throws ApiDocumentException {
        ApiDocument document = OpenApi.text("""
                openapi: 3.1.0
                info: {title: Logins, version: '1'}
                security:
                  - {key: []}
                components:
                  securitySchemes:
                    key: {type: apiKey, in: header, name: X-Key}
                    bearer: {type: http, scheme: Bearer}
                paths:
                  /keyed:
                    get:
                """ + LISTING + """
                  /public:
                    get:
                      security: []
                """ + LISTING);
        ApiOutline outline = OpenApi.reader().read(document, List.of("/keyed", "/public"));
        assertEquals(List.of(new LoginOption.ApiKey("key", "header", "X-Key")), outline.logins());
        assertEquals(List.of(List.of("key"), List.of()),
                outline.resources().stream().map(Resource::logins).toList());
        assertTrue(outline.notes().stream().noneMatch(note -> note.contains("requires no security scheme")),
                outline.notes()::toString);
    }

    @Test
    void aDocumentThatRequiresNoSchemeTakesEveryOneItDefines() throws ApiDocumentException {
        ApiDocument document = OpenApi.text("""
                openapi: 3.1.0
                info: {title: Logins, version: '1'}
                components:
                  securitySchemes:
                    bearer: {type: http, scheme: Bearer}
                    key: {type: apiKey, in: header, name: X-Key}
                paths:
                  /open:
                    get:
                """ + LISTING);
        ApiOutline outline = OpenApi.reader().read(document, List.of("/open"));
        assertEquals(List.of(new LoginOption.HttpAuth("bearer", "bearer"),
                new LoginOption.ApiKey("key", "header", "X-Key")), outline.logins());
        assertEquals(List.of("bearer", "key"), outline.resources().getFirst().logins());
        assertTrue(outline.notes().contains("The document requires no security scheme of an operation: the draft"
                + " takes every scheme it defines."), outline.notes()::toString);
    }
}
