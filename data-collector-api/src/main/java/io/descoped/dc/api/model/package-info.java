/**
 * The model of a specification as an author writes it: functions that make a request or page through a source (a
 * feed, with its first value, its next value and what stops it), and the steps of an answer (its items, each with one
 * split and one key, and what is stored for an item). The model is plain data in records, and depends on nothing but the JDK.
 * <p>
 * This package is the root of the model, which is split by the features of the language: the root holds what every
 * feature shares (the {@link io.descoped.dc.api.model.Specification}, the sealed roots {@link io.descoped.dc.api.model.Function}
 * and {@link io.descoped.dc.api.model.Login}, the values and queries a text is made of, and
 * {@link io.descoped.dc.api.model.SpecificationDump}); {@code io.descoped.dc.api.model.api},
 * {@code io.descoped.dc.api.model.crawl}, {@code io.descoped.dc.api.model.journey},
 * {@code io.descoped.dc.api.model.auth} and {@code io.descoped.dc.api.model.connector} hold the records of the words
 * of each feature. A feature package takes only
 * from the root and from the features it builds on (crawl and journey from api; auth from api, crawl and journey; a connector from api and auth); the root names a feature only in
 * the {@code permits} of a sealed family and in the fields of the {@code Specification}.
 * <p>
 * The records are in sealed families: {@link io.descoped.dc.api.model.Function}, {@link io.descoped.dc.api.model.api.Step},
 * {@link io.descoped.dc.api.model.Value}, {@link io.descoped.dc.api.model.api.RequestBody} and {@link io.descoped.dc.api.model.Query}. A record checks only what
 * it can know alone: that a required part is there, that a name is not blank, that a number is in its range. Whether
 * the records fit together (a call to a function the specification has, a start function that is one of its
 * functions, a store inside items, a body on a request whose method sends none) is not checked here:
 * {@link io.descoped.dc.api.plan.ModelChecks} checks what the structure of a model decides of it.
 * <p>
 * The lists and maps of a record are unmodifiable copies and keep the order they were given in. The
 * {@code toString} of a record never shows text that may be a secret: the text of a template or a query, the
 * arguments of a call, the value of a literal, and what holds such text. {@link io.descoped.dc.api.model.SpecificationDump} prints a model with its texts.
 * <p>
 * Stable: part of the plug-in API (semver from the first SDK release).
 */
package io.descoped.dc.api.model;
