package io.descoped.dc.api.model;

/**
 * The condition that ends a {@link Paginate}, read once after each page.
 */
public sealed interface Condition permits IsNull, IsTrue {
}
