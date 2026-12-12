package io.descoped.dc.api.draft;

import java.util.List;

/**
 * A reader of the API documents of one format, which dc drafts a specification from. dc finds it by its name among
 * the providers of this service, its own and those of the plug-ins an operator installed. A reader reads the bytes it
 * is given and nothing else: it fetches nothing (no reference of a document, no schema, no DTD), runs nothing, and
 * keeps no state between calls, so the same document gives an equal outline each time. It refuses a document with a
 * DOCTYPE or an external entity. Its constructor and {@link #name()} are cheap and do no I/O.
 */
public interface ApiDocumentReader {

    /**
     * The name of the reader, unique among the readers: {@code odata}, {@code openapi}.
     *
     * @return the name
     */
    String name();

    /**
     * What the reader reads, for people: {@code OData CSDL XML 4.0 and 4.01}.
     *
     * @return the title
     */
    String title();

    /**
     * Whether a document is of this reader's format, by its first bytes, without reading it.
     *
     * @param head the first bytes of the document, at most 4,096 of them
     * @return {@code true} when the reader reads it
     */
    boolean reads(byte[] head);

    /**
     * What a draft could be made of: the path of each resource the document lists, such as {@code /users} or
     * {@code /users/delta}, in the document's order.
     *
     * @param document the document
     * @return the paths of the resources
     * @throws ApiDocumentException if the document cannot be read
     */
    List<String> resources(ApiDocument document) throws ApiDocumentException;

    /**
     * Reads the outline of the resources a person chose.
     *
     * @param document  the document
     * @param resources the paths of the resources, each one of {@link #resources(ApiDocument)} or a path the document
     *                  resolves, such as {@code /drives/{drive}/root/delta}
     * @return the outline
     * @throws ApiDocumentException if the document cannot be read, or does not have a resource
     */
    ApiOutline read(ApiDocument document, List<String> resources) throws ApiDocumentException;
}
