package io.descoped.dc.api.grammar;

/**
 * A word of dc's that a connector's block may take: dc gives it its meaning, as it does in its own blocks.
 */
public enum TakenWord {

    /**
     * The line {@code auth name} of the feature {@code auth}: the login whose session every request of the connector
     * sends, but one that names another login of the block, which a slot of the kind {@link SlotKind#LOGIN} names. A
     * text that writes it names {@code auth} on its {@code uses} line, and the connector builds on {@code auth}.
     */
    AUTH
}
