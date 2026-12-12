/**
 * Drafts of specifications from API documents: {@link io.descoped.dc.dsl.model.draft.SpecificationDrafts} turns the
 * outline a reader of the plug-in API read ({@code io.descoped.dc.api.draft}) into the model of a specification, with
 * notes that {@link io.descoped.dc.dsl.model.SpecificationPrinter} prints as comments, and warnings
 * ({@link io.descoped.dc.dsl.model.draft.DraftCodes}). A draft is for a person to review: the text is the source of
 * truth, and every place where the document is silent on what a collection needs (its order, its deletions, its
 * logins, its limits) is a comment. It knows no format: each format is read by its reader, a plug-in. It takes from
 * the root of this module and the model of the plug-in API, and no other package of the module takes from it.
 */
package io.descoped.dc.dsl.model.draft;
