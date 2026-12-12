/**
 * The service interface of the readers of API documents, from which dc drafts a specification for a person to review:
 * an {@link io.descoped.dc.api.draft.ApiDocumentReader}, found by its name, reads a document of one format (an OData
 * {@code $metadata}, an OpenAPI document), given as an {@link io.descoped.dc.api.draft.ApiDocument}, into an
 * {@link io.descoped.dc.api.draft.ApiOutline}: the resources a collection could list, each with the shape of its items,
 * how it pages, whether it tracks changes, the options it leaves unset, and the logins the document declares. Each
 * thing a reader found says how it knows it ({@link io.descoped.dc.api.draft.Found}). The outline holds no free text of
 * the document: only names, enum values and numbers of at most {@value io.descoped.dc.api.draft.ApiOutline#MOST_WORD}
 * characters, paths, and the reader's own sentences, none with a character that does not show; the records refuse
 * anything else. A field of an item is a path of property names, never a query: the generator of the draft, in
 * data-collector-dsl-model, writes the queries. A reader runs nothing and fetches nothing.
 * <p>
 * Stable: part of the plug-in API (semver from the first SDK release).
 */
package io.descoped.dc.api.draft;
