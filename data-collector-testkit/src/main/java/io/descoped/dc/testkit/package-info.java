/**
 * The test kit of dc: what someone who writes a specification or a plug-in tests it with, against dc itself.
 * {@link io.descoped.dc.testkit.SpecificationCase} runs the text of a specification against a source the test scripts
 * or has recorded, tries one page of it, and reads back what a run did: how it ended
 * ({@link io.descoped.dc.testkit.Ending}), the stream and its pages ({@link io.descoped.dc.testkit.Message}) and the
 * requests the source got. {@link io.descoped.dc.testkit.StreamGuarantees} says what an interrupted and resumed run
 * breaks of what dc guarantees of a stream.
 * <p>
 * This package is stable: from the first SDK release a minor version only adds to it, and a removal or a change needs
 * a major. Its signatures have types of the JDK, of the plug-in API, of the embedding API of core and of
 * {@code data-collector-testutils}, and no class of the engine.
 */
package io.descoped.dc.testkit;
