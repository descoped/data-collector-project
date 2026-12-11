/**
 * The search of a heap for a secret: {@link io.descoped.dc.testkit.heap.HeapCanary} runs a child JVM that reads a
 * random value only through the path under test, dumps its heap ({@link io.descoped.dc.testkit.heap.HeapDump}) and
 * finds where the value was left.
 * <p>
 * This package is stable, as the kit is.
 */
package io.descoped.dc.testkit.heap;
