package io.descoped.dc.apidoc.openapi.tests;

import io.descoped.dc.api.draft.ApiDocument;
import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.api.draft.ApiOutline.PageSize;
import io.descoped.dc.api.draft.ApiOutline.QueryOption;
import io.descoped.dc.api.draft.Found;
import io.descoped.dc.api.draft.Paging;
import io.descoped.dc.api.draft.Resource;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The paging of a made-up document, a path for each way the reader knows it: Speakeasy's
 * {@code x-speakeasy-pagination} by a cursor, by an offset and by a page, its inputs read from the query's
 * parameters only, and a type or an output the reader does not read, or no input to start from, whose paging is
 * read by the names instead;
 * Microsoft's {@code x-ms-pageable} that declares one page, and one whose next link is no name; HAL's
 * {@code next.href}; and a page number whose first page the document does not say.
 */
class OpenApiPagingTest {

    private static final String SPEAKEASY = "Paged as the document's x-speakeasy-pagination declares.";
    private static final String UNREAD = "The document's x-speakeasy-pagination is not one the reader supports: its"
            + " paging is derived from the names of the parameters.";
    private static final String OFFSET = "The offset advances by the requested page size";
    private static final String GUESS = "The document does not specify the number of the first page: 1 is a guess.";

    private static final ApiDocument PAGING = OpenApi.text("""
            openapi: 3.1.0
            info: {title: Paging, version: '1'}
            paths:
              /cursors:
                get:
                  parameters:
                    - {name: after, in: query, schema: {type: string}}
                    - {name: max, in: query, schema: {type: integer, maximum: 50}}
                    - {name: q, in: query, schema: {type: string}}
                  x-speakeasy-pagination:
                    type: cursor
                    inputs:
                      - {name: after, in: parameters, type: cursor}
                      - {name: max, in: parameters, type: limit}
                      - {name: q, in: requestBody, type: offset}
                    outputs: {nextCursor: $.meta.next, results: $.data.entries}
                  responses:
                    '200':
                      description: d
                      content:
                        application/json:
                          schema:
                            type: object
                            properties:
                              data:
                                type: object
                                properties:
                                  entries: {type: array, items: {type: object, properties: {id: {type: string}}}}
                              meta: {type: object, properties: {next: {type: string}}}
              /offsets:
                get:
                  parameters:
                    - {name: skip, in: query, schema: {type: integer}}
                    - {name: take, in: query, schema: {type: integer, default: 25}}
                  x-speakeasy-pagination:
                    type: offsetLimit
                    inputs:
                      - {name: skip, in: parameters, type: offset}
                      - {name: take, in: parameters, type: limit}
                    outputs: {results: $}
                  responses:
                    '200':
                      description: d
                      content:
                        application/json:
                          schema: {type: array, items: {type: object, properties: {id: {type: string}}}}
              /pages:
                get:
                  parameters:
                    - {name: p, in: query, schema: {type: integer, minimum: 0}}
                  x-speakeasy-pagination:
                    type: offsetLimit
                    inputs:
                      - {name: p, in: parameters, type: page}
                  responses:
                    '200':
                      description: d
                      content:
                        application/json:
                          schema: {type: array, items: {type: object, properties: {id: {type: string}}}}
              /numbered:
                get:
                  parameters:
                    - {name: offset, in: query, schema: {type: integer}}
                    - {name: limit, in: query, schema: {type: integer, maximum: 200}}
                  x-speakeasy-pagination:
                    type: numbered
                    inputs:
                      - {name: offset, in: parameters, type: offset}
                  responses:
                    '200':
                      description: d
                      content:
                        application/json:
                          schema:
                            type: object
                            properties:
                              results: {type: array, items: {type: object, properties: {id: {type: string}}}}
              /bracketed:
                get:
                  parameters:
                    - {name: cursor, in: query, schema: {type: string}}
                  x-speakeasy-pagination:
                    type: cursor
                    inputs:
                      - {name: cursor, in: parameters, type: cursor}
                    outputs: {nextCursor: '$["next"]'}
                  responses:
                    '200':
                      description: d
                      content:
                        application/json:
                          schema: {type: array, items: {type: object, properties: {id: {type: string}}}}
              /cursorless:
                get:
                  parameters:
                    - {name: size, in: query, schema: {type: integer, maximum: 10}}
                  x-speakeasy-pagination:
                    type: cursor
                    inputs:
                      - {name: size, in: parameters, type: limit}
                    outputs: {nextCursor: $.next}
                  responses:
                    '200':
                      description: d
                      content:
                        application/json:
                          schema: {type: array, items: {type: object, properties: {id: {type: string}}}}
              /limited:
                get:
                  parameters:
                    - {name: size, in: query, schema: {type: integer, maximum: 10}}
                  x-speakeasy-pagination:
                    type: offsetLimit
                    inputs:
                      - {name: size, in: parameters, type: limit}
                  responses:
                    '200':
                      description: d
                      content:
                        application/json:
                          schema: {type: array, items: {type: object, properties: {id: {type: string}}}}
              /single:
                get:
                  x-ms-pageable: {nextLinkName: null, itemName: things}
                  responses:
                    '200':
                      description: d
                      content:
                        application/json:
                          schema:
                            type: object
                            properties:
                              things: {type: array, items: {type: object, properties: {id: {type: string}}}}
                              nextLink: {type: string}
              /unnamed:
                get:
                  x-ms-pageable: {nextLinkName: 7}
                  responses:
                    '200':
                      description: d
                      content:
                        application/json:
                          schema:
                            type: object
                            properties:
                              value: {type: array, items: {type: object, properties: {id: {type: string}}}}
                              nextLink: {type: string}
              /hal:
                get:
                  parameters:
                    - {name: limit, in: query, schema: {type: integer, maximum: 50.5}}
                  responses:
                    '200':
                      description: d
                      content:
                        application/json:
                          schema:
                            type: object
                            properties:
                              items: {type: array, items: {type: object, properties: {id: {type: string}}}}
                              _links:
                                type: object
                                properties:
                                  self: {type: object, properties: {href: {type: string}}}
                                  next: {type: object, properties: {href: {type: string}}}
              /guessed:
                get:
                  parameters:
                    - {name: page, in: query, schema: {type: integer}}
                    - {name: per_page, in: query, schema: {type: integer, default: 30}}
                  responses:
                    '200':
                      description: d
                      content:
                        application/json:
                          schema: {type: array, items: {type: object, properties: {id: {type: string}}}}
            """);

    @Test
    void speakeasysCursorWithItsInputsFromTheParameters() throws ApiDocumentException {
        Resource cursors = resource("/cursors");
        assertEquals(new Paging.Cursor("after", List.of("meta", "next"), Found.DECLARED), cursors.paging());
        assertEquals(new PageSize("max", 50, Found.DECLARED), cursors.pageSize());
        assertEquals(List.of("data", "entries"), cursors.items().split());
        // an input of the body is no parameter of the query: the draft leaves it unset
        assertEquals(List.of("q"), cursors.unset().stream().map(QueryOption::name).toList());
        assertEquals(SPEAKEASY, cursors.notes().getFirst());
    }

    @Test
    void speakeasysOffsetLimitByAnOffsetAndByAPage() throws ApiDocumentException {
        Resource offsets = resource("/offsets");
        assertEquals(new Paging.Offset("skip", Found.DECLARED), offsets.paging());
        assertEquals(new PageSize("take", 25, Found.DECLARED), offsets.pageSize());
        assertEquals(List.of(), offsets.items().split());
        assertEquals(List.of(), offsets.unset());
        assertEquals(SPEAKEASY, offsets.notes().getFirst());
        assertTrue(offsets.notes().get(1).startsWith(OFFSET), offsets.notes()::toString);

        Resource pages = resource("/pages");
        assertEquals(new Paging.PageNumber("p", 0, Found.DECLARED), pages.paging());
        assertNull(pages.pageSize());
        assertEquals(SPEAKEASY, pages.notes().getFirst());
        assertTrue(pages.notes().stream().noneMatch(GUESS::equals), pages.notes()::toString);
    }

    @Test
    void speakeasysTypeOrOutputTheReaderDoesNotReadFallsBackToTheNames() throws ApiDocumentException {
        Resource numbered = resource("/numbered");
        assertEquals(new Paging.Offset("offset", Found.BY_NAME), numbered.paging());
        assertEquals(new PageSize("limit", 200, Found.DECLARED), numbered.pageSize());
        assertEquals(List.of("results"), numbered.items().split());
        assertEquals(UNREAD, numbered.notes().getFirst());
        assertTrue(numbered.notes().get(1).startsWith(OFFSET), numbered.notes()::toString);

        // a JSONPath of brackets is not one of names
        Resource bracketed = resource("/bracketed");
        assertEquals(new Paging.NoPaging(), bracketed.paging());
        assertEquals(UNREAD, bracketed.notes().getFirst());

        // a cursor, or an offsetLimit, of no input that says where to start
        for (String path : List.of("/cursorless", "/limited")) {
            Resource limited = resource(path);
            assertEquals(new Paging.NoPaging(), limited.paging(), path);
            assertEquals(new PageSize("size", 10, Found.DECLARED), limited.pageSize(), path);
            assertEquals(UNREAD, limited.notes().getFirst(), path);
        }
    }

    @Test
    void msPageableOfOnePageAndOfANextLinkThatIsNoName() throws ApiDocumentException {
        Resource single = resource("/single");
        assertEquals(new Paging.NoPaging(), single.paging());
        assertEquals(List.of("things"), single.items().split());
        assertEquals("The document's x-ms-pageable declares that the response is one page.",
                single.notes().getFirst());

        // a next link that is no name declares nothing: the names find it
        Resource unnamed = resource("/unnamed");
        assertEquals(new Paging.NextLink(List.of("nextLink"), Found.BY_NAME), unnamed.paging());
        assertEquals(List.of("value"), unnamed.items().split());
    }

    @Test
    void halsNextHref() throws ApiDocumentException {
        Resource hal = resource("/hal");
        assertEquals(new Paging.NextLink(List.of("_links", "next", "href"), Found.BY_NAME), hal.paging());
        assertEquals(List.of("items"), hal.items().split());
        // a fraction is no size of a page
        assertNull(hal.pageSize());
    }

    @Test
    void aPageNumberWithNoFirstPageGuessesOne() throws ApiDocumentException {
        Resource guessed = resource("/guessed");
        assertEquals(new Paging.PageNumber("page", 1, Found.BY_NAME), guessed.paging());
        assertEquals(new PageSize("per_page", 30, Found.DECLARED), guessed.pageSize());
        assertTrue(guessed.notes().contains(GUESS), guessed.notes()::toString);
    }

    private static Resource resource(String path) throws ApiDocumentException {
        assertTrue(OpenApi.reader().resources(PAGING).contains(path), path);
        return OpenApi.reader().read(PAGING, List.of(path)).resources().getFirst();
    }
}
