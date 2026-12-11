/**
 * The golden file of a stream: {@link io.descoped.dc.testkit.stream.StreamSnapshot} reads a topic of a store and
 * writes each message's position and its contents by hash, which a test holds to a file ({@code -Dgolden.update=true}
 * writes it).
 * <p>
 * This package is stable, as the kit is.
 */
package io.descoped.dc.testkit.stream;
