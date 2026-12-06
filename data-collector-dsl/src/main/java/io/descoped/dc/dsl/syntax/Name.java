package io.descoped.dc.dsl.syntax;

/**
 * A name or a word. In the four places where a name is read by another system (a header, a claim, a part, an entry
 * of a store's state) it may also be written as a string of plain text, <code>"X-Api.Version"</code>. The record does
 * not check that the text and the written form agree: {@code Tokens.name} gives a name whose written form reads back
 * as its text.
 *
 * @param span    where it is in the text
 * @param text    the name: the word, or the text of the string with each escape replaced by the character it stands
 *                for
 * @param written the name as written: the word, or the string with its quotes and its escapes
 */
public record Name(Span span, String text, String written) implements CallArgument {

    /**
     * A name written as a word.
     *
     * @param span where it is in the text
     * @param word the word, as written
     */
    public Name(Span span, String word) {
        this(span, word, word);
    }

    /**
     * Whether the name is written as a string.
     *
     * @return {@code true} when it is written <code>"..."</code>
     */
    public boolean isString() {
        return written.startsWith("\"");
    }
}
