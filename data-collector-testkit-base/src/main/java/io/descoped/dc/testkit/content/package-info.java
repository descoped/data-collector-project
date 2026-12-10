/**
 * Content stores for a test: {@link io.descoped.dc.testkit.content.RefusingContentStore} wraps a store and refuses the
 * publish of a position and every later publish to its topic, so a test stops a run where it likes and resumes it.
 * <p>
 * This package is stable, as the kit is.
 */
package io.descoped.dc.testkit.content;
