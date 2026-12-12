package io.descoped.dc.core.connector;

import io.descoped.dc.api.grammar.Field;
import io.descoped.dc.api.grammar.Line;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.plan.StepAddress;

import java.util.ArrayList;
import java.util.List;

/**
 * The values a text wrote in the block of a connector, each with its place in the model: a line of the block is
 * {@code StepAddress.of(id).step("lines", i)}, the lines of a block it opens {@code .step("lines", j)} under it, and a
 * field of a slot {@code .part(slot).index(k)} under its line, as the places of a text have them.
 */
public final class ConnectorValues {

    private static final String LINES = "lines";

    private ConnectorValues() {
    }

    /**
     * A value of a slot, at its place.
     *
     * @param line  the address of its line
     * @param slot  the name of its slot
     * @param index its index among the fields of the slot
     * @param word  the word of its line
     * @param value the value, unfilled
     */
    public record Written(StepAddress line, String slot, int index, String word, Value value) {

        /**
         * The address of the field.
         *
         * @return the address
         */
        public StepAddress at() {
            return line.part(slot).index(index);
        }
    }

    /**
     * Every value of a connector's block, in the order written.
     *
     * @param connector the connector
     * @return the values
     */
    public static List<Written> of(Connector connector) {
        List<Written> values = new ArrayList<>();
        lines(connector.lines(), StepAddress.of(connector.id()), values);
        return values;
    }

    /**
     * The address of each line of a connector's block, nested lines too, in the order written.
     *
     * @param connector the connector
     * @param visitor   given each line with its address
     */
    public static void lines(Connector connector, LineVisitor visitor) {
        lines(connector.lines(), StepAddress.of(connector.id()), visitor);
    }

    /** Given a line of a connector's block with its address. */
    @FunctionalInterface
    public interface LineVisitor {

        /**
         * A line.
         *
         * @param line the line
         * @param at   its address
         */
        void line(Line line, StepAddress at);
    }

    private static void lines(List<Line> lines, StepAddress at, LineVisitor visitor) {
        for (int i = 0; i < lines.size(); i++) {
            StepAddress line = at.step(LINES, i);
            visitor.line(lines.get(i), line);
            lines(lines.get(i).lines(), line, visitor);
        }
    }

    private static void lines(List<Line> lines, StepAddress at, List<Written> values) {
        lines(lines, at, (line, address) -> line.fields().forEach((slot, fields) -> {
            for (int k = 0; k < fields.size(); k++) {
                if (fields.get(k) instanceof Field.Text(var value)) {
                    values.add(new Written(address, slot, k, line.word(), value));
                }
            }
        }));
    }
}
