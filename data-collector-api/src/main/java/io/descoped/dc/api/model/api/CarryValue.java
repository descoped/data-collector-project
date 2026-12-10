package io.descoped.dc.api.model.api;

/**
 * How a carried value ({@link Carry}) is read: by a query of the page where the pass ends, or as the time the pass
 * started.
 */
public sealed interface CarryValue permits CarryQuery, CarryStarted {
}
