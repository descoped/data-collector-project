package io.descoped.dc.api.grammar;

import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.core.ModelCollections;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * A line a text wrote in a connector's block, in the connector's terms: its word, what it wrote in each slot of the
 * word, which options and alternatives it wrote, and the lines of the block it opened.
 * <p>
 * A slot written once has one field; a slot in a repeat has one field for each time, in order. An option, or an
 * alternative of a choice, that starts with a keyword or a sign is in {@link #marks()} by that keyword or sign when the
 * text wrote it; an alternative that starts with a slot was written when none of the choice's keywords is a mark.
 * <p>
 * A line holds no place in the text, so a line read from a text equals the line read from the text printed from it;
 * dc finds a line's place by the line itself, so a {@link Problem} names the very line the connector was given.
 *
 * @param word   the word
 * @param fields the fields by the names of their slots, each a list of one or more, in the order written
 * @param marks  the keywords and signs of the options and alternatives written
 * @param lines  the lines of the block the line opened, in the order written; empty when it opens none
 */
public record Line(String word, Map<String, List<Field>> fields, Set<String> marks, List<Line> lines) {

    /**
     * Creates the line, with unmodifiable copies of its parts, in the order given.
     *
     * @param word   the word
     * @param fields the fields
     * @param marks  the marks
     * @param lines  the lines
     * @throws NullPointerException     if a part, a field or a line is {@code null}
     * @throws IllegalArgumentException if the word or a slot's name is blank, or a slot has no field
     */
    public Line {
        ModelCollections.name(word, "word");
        fields = ModelCollections.mapOfLists(fields, "fields");
        marks = Collections.unmodifiableSet(new LinkedHashSet<>(ModelCollections.list(List.copyOf(marks), "marks")));
        lines = ModelCollections.list(lines, "lines");
    }

    /**
     * The fields of a slot.
     *
     * @param slot the name of the slot
     * @return its fields, in order; empty when the text left it out
     */
    public List<Field> fields(String slot) {
        return fields.getOrDefault(Objects.requireNonNull(slot, "slot"), List.of());
    }

    /**
     * Whether the text wrote an option or an alternative that starts with a keyword or a sign.
     *
     * @param mark the keyword or the sign
     * @return {@code true} when it wrote it
     */
    public boolean has(String mark) {
        return marks.contains(mark);
    }

    /**
     * The name of a slot of the kind {@code name} or {@code data-name}: its first field.
     *
     * @param slot the name of the slot
     * @return the name, or {@code null} when the text left it out
     * @throws IllegalArgumentException if the slot holds no name
     */
    public String name(String slot) {
        return first(slot, Field.Name.class) instanceof Field.Name(var name) ? name : null;
    }

    /**
     * The names of a slot of the kind {@code name} or {@code data-name} in a repeat.
     *
     * @param slot the name of the slot
     * @return the names, in order; empty when the text left it out
     * @throws IllegalArgumentException if the slot holds no name
     */
    public List<String> names(String slot) {
        return fields(slot).stream().map(field -> as(slot, field, Field.Name.class).name()).toList();
    }

    /**
     * The value of a slot of the kind {@code string} or {@code value}: its first field.
     *
     * @param slot the name of the slot
     * @return the value, unfilled, or {@code null} when the text left it out
     * @throws IllegalArgumentException if the slot holds no value
     */
    public Value text(String slot) {
        return first(slot, Field.Text.class) instanceof Field.Text(var value) ? value : null;
    }

    /**
     * The values of a slot of the kind {@code string} or {@code value} in a repeat.
     *
     * @param slot the name of the slot
     * @return the values, unfilled, in order; empty when the text left it out
     * @throws IllegalArgumentException if the slot holds no value
     */
    public List<Value> texts(String slot) {
        return fields(slot).stream().map(field -> as(slot, field, Field.Text.class).value()).toList();
    }

    /**
     * The number of a slot of the kind {@code number}: its first field.
     *
     * @param slot the name of the slot
     * @return the number, or {@code null} when the text left it out
     * @throws IllegalArgumentException if the slot holds no number
     */
    public Long number(String slot) {
        return first(slot, Field.Number.class) instanceof Field.Number(var number) ? number : null;
    }

    /**
     * The duration of a slot of the kind {@code duration}: its first field.
     *
     * @param slot the name of the slot
     * @return the duration, or {@code null} when the text left it out
     * @throws IllegalArgumentException if the slot holds no duration
     */
    public Duration duration(String slot) {
        return first(slot, Field.Time.class) instanceof Field.Time(var duration) ? duration : null;
    }

    /**
     * The login of a slot of the kind {@code login}: its first field, the name of a login the specification declares,
     * which an ask names to be sent with that login ({@code Ask.withLogin}). New since the first version of the
     * plug-in API.
     *
     * @param slot the name of the slot
     * @return the name of the login, or {@code null} when the text left it out
     * @throws IllegalArgumentException if the slot holds no login
     */
    public String login(String slot) {
        return first(slot, Field.Login.class) instanceof Field.Login(var login) ? login : null;
    }

    /**
     * The lines of its block that start with a word.
     *
     * @param word the word
     * @return the lines, in order
     */
    public List<Line> lines(String word) {
        Objects.requireNonNull(word, "word");
        return lines.stream().filter(line -> line.word().equals(word)).toList();
    }

    private Field first(String slot, Class<? extends Field> kind) {
        List<Field> written = fields(slot);
        return written.isEmpty() ? null : as(slot, written.getFirst(), kind);
    }

    private static <F extends Field> F as(String slot, Field field, Class<F> kind) {
        if (!kind.isInstance(field)) {
            throw new IllegalArgumentException("the slot " + slot + " contains a " + field.getClass().getSimpleName()
                    + ", not a " + kind.getSimpleName());
        }
        return kind.cast(field);
    }

    /**
     * The word, the names of the slots written, the marks and the lines, without a value: a value may read a
     * parameter or a setting.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "Line[word=" + word + ", fields=" + fields.keySet() + ", marks=" + marks + ", lines=" + lines + "]";
    }
}
