package io.descoped.dc.dsl.model;

import io.descoped.dc.api.plan.StepAddress;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Notes that {@link SpecificationPrinter#print(io.descoped.dc.api.model.Specification,
 * io.descoped.dc.dsl.language.Language, PrintNotes)} prints as comments: lines of text at places of the model, each
 * printed as <code>// line</code> on a line of its own before the statement at its place. The reader reads no
 * comment, so a text printed with notes reads back to the same model as one printed without them. It is plain data
 * and cannot be changed; {@link #with(Place, List)} gives a copy with more lines.
 * <p>
 * A place is the specification (the lines before <code>specification</code>), its <code>topic</code>, a
 * <code>parameter</code> by its name, the <code>source</code>, a login by its id, or a place of a function as
 * {@link TextPlaces} names it by a {@link StepAddress}: the function, a step ({@code feed#0}, {@code feed#0.1}), a line
 * of a feed ({@code :start}, {@code :next}, {@code :stop}, {@code :carry[0]}, {@code :restart}), and a line of a
 * request or a feed ({@code :login}, the <code>auth</code> line, and {@code :headers[name][0]}, a header line). A
 * place the model does not have, and a line with a line end or another character that does not show, is a diagnostic
 * of the printing ({@link PrintCodes#NOTE_PLACE}, {@link PrintCodes#NOTE_LINE}), and there is no text: a note never
 * adds a statement.
 *
 * @param lines the lines at each place, in the order they are printed
 */
public record PrintNotes(Map<Place, List<String>> lines) {

    /** No notes: a text printed with them is the text {@link SpecificationPrinter#print} prints. */
    public static final PrintNotes NONE = new PrintNotes(Map.of());

    /**
     * Creates the notes; the map and its lists are copied, in their order.
     *
     * @param lines the lines at each place
     * @throws NullPointerException if the map, a place or a line is {@code null}
     */
    public PrintNotes {
        Objects.requireNonNull(lines, "lines");
        Map<Place, List<String>> copy = new LinkedHashMap<>();
        lines.forEach((place, text) -> {
            Objects.requireNonNull(place, "place");
            List<String> copied = new ArrayList<>(text.size());
            text.forEach(line -> copied.add(Objects.requireNonNull(line, "line")));
            copy.put(place, Collections.unmodifiableList(copied));
        });
        lines = Collections.unmodifiableMap(copy);
    }

    /**
     * Whether a character shows: a control, a format character, a lone surrogate, a character with no meaning, and a
     * space or a line separator other than the plain space do not. The one rule of what a comment and a message may
     * hold.
     *
     * @param codePoint the character
     * @return whether it shows
     */
    public static boolean shows(int codePoint) {
        return switch (Character.getType(codePoint)) {
            case Character.CONTROL, Character.FORMAT, Character.SURROGATE, Character.UNASSIGNED,
                 Character.PRIVATE_USE, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> false;
            case Character.SPACE_SEPARATOR -> codePoint == ' ';
            default -> true;
        };
    }

    /**
     * A text as a line of a note may hold it: each character that does not show (a line end, a no-break space, a
     * private-use character) written as its code, such as {@code U+00A0}. A note of a draft is written so, since an
     * outline holds characters that a comment cannot.
     *
     * @param text the text
     * @return the text, or the same text when every character shows
     */
    public static String written(String text) {
        StringBuilder written = new StringBuilder(text.length());
        text.codePoints().forEach(codePoint -> {
            if (codePoint == ' ' || shows(codePoint)) {
                written.appendCodePoint(codePoint);
            } else {
                written.append(String.format("U+%04X", codePoint));
            }
        });
        return written.toString();
    }

    /**
     * These notes with more lines at a place, after the lines it has.
     *
     * @param place the place
     * @param added the lines
     * @return the notes
     */
    public PrintNotes with(Place place, List<String> added) {
        Map<Place, List<String>> copy = new LinkedHashMap<>(lines);
        List<String> at = new ArrayList<>(copy.getOrDefault(Objects.requireNonNull(place, "place"), List.of()));
        at.addAll(added);
        copy.put(place, at);
        return new PrintNotes(copy);
    }

    /**
     * The lines at a place.
     *
     * @param place the place
     * @return the lines, empty when it has none
     */
    public List<String> at(Place place) {
        return lines.getOrDefault(place, List.of());
    }

    /**
     * A place of a model that a note is printed before.
     *
     * @param kind    what kind of place it is
     * @param name    the name of the parameter or the id of the login; {@code null} for the other kinds
     * @param address the address of a place of a function; {@code null} for the other kinds
     */
    public record Place(Kind kind, String name, StepAddress address) {

        /**
         * Creates the place.
         *
         * @param kind    the kind
         * @param name    the name, for a parameter and a login
         * @param address the address, for a place of a function
         * @throws NullPointerException     if the kind is {@code null}
         * @throws IllegalArgumentException if the name or the address is not given for its kind alone
         */
        public Place {
            Objects.requireNonNull(kind, "kind");
            boolean named = kind == Kind.PARAMETER || kind == Kind.LOGIN;
            if (named != (name != null) || (kind == Kind.AT) != (address != null)) {
                throw new IllegalArgumentException("a name applies to a parameter and a login, an address to a"
                        + " location in a function, and neither to another location");
            }
        }

        /**
         * The lines before <code>specification</code>.
         *
         * @return the place
         */
        public static Place specification() {
            return new Place(Kind.SPECIFICATION, null, null);
        }

        /**
         * The <code>topic</code> line.
         *
         * @return the place
         */
        public static Place topic() {
            return new Place(Kind.TOPIC, null, null);
        }

        /**
         * A <code>parameter</code> line.
         *
         * @param name the name of the parameter
         * @return the place
         */
        public static Place parameter(String name) {
            return new Place(Kind.PARAMETER, Objects.requireNonNull(name, "name"), null);
        }

        /**
         * The <code>source</code>.
         *
         * @return the place
         */
        public static Place source() {
            return new Place(Kind.SOURCE, null, null);
        }

        /**
         * A login.
         *
         * @param id the id of the login
         * @return the place
         */
        public static Place login(String id) {
            return new Place(Kind.LOGIN, Objects.requireNonNull(id, "id"), null);
        }

        /**
         * A place of a function: the function, a step, or a line of a feed or a request.
         *
         * @param address the address, as {@link TextPlaces} names it
         * @return the place
         */
        public static Place at(StepAddress address) {
            return new Place(Kind.AT, null, Objects.requireNonNull(address, "address"));
        }

        @Override
        public String toString() {
            return switch (kind) {
                case SPECIFICATION -> "the specification";
                case TOPIC -> "the topic";
                case PARAMETER -> "the parameter " + name;
                case SOURCE -> "the source";
                case LOGIN -> "the login " + name;
                case AT -> address.toString();
            };
        }
    }

    /**
     * The kinds of place.
     */
    public enum Kind {
        /** The lines before <code>specification</code>. */
        SPECIFICATION,
        /** The <code>topic</code> line. */
        TOPIC,
        /** A <code>parameter</code> line, by its name. */
        PARAMETER,
        /** The <code>source</code>. */
        SOURCE,
        /** A login, by its id. */
        LOGIN,
        /** A place of a function, by its address. */
        AT
    }
}
