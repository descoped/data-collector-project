package io.descoped.dc.dsl.core;

import io.descoped.dc.dsl.syntax.Statement;

/**
 * The printing of the statements of a feature: it prints those whose words the feature owns, with the layout of lines
 * and blocks that the {@link Printer} gives, and leaves every other statement to the printing of its own feature.
 */
@FunctionalInterface
public interface FeaturePrinting {

    /**
     * Prints a statement when it is one of the feature's.
     *
     * @param statement the statement
     * @param printer   the printer, whose layout of lines and blocks the statement is printed in
     * @return {@code true} when the statement is the feature's and has been printed
     * @throws IllegalArgumentException if the statement lacks a part the grammar requires
     */
    boolean print(Statement statement, Printer printer);
}
