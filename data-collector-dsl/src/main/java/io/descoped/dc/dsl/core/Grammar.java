package io.descoped.dc.dsl.core;

import io.descoped.dc.dsl.language.Word;
import io.descoped.dc.dsl.syntax.Statement;

/**
 * The grammar of a feature: it parses the statement a word of the feature starts, at the current token of the parser it
 * was made for, and says where else than at a {@code '}'} a block of its words ends.
 */
public interface Grammar {

    /**
     * Parses the statement a word of the feature starts, where it stands.
     *
     * @param word the word, at the current token
     * @return the statement
     */
    Statement statement(Word word);

    /**
     * Whether this grammar, and not the one of the feature that owns the word, parses a word where it stands: a word
     * of another feature that a block of this feature takes, and that this feature's statements are made of.
     *
     * @param word the word, at the current token
     * @return {@code true} when this grammar parses it
     */
    default boolean takes(Word word) {
        return false;
    }

    /**
     * Whether a token, first on its line, ends the block opened at {@code open} although it is no {@code '}'}: a line
     * of the feature that belongs to the block around it.
     *
     * @param open  the token that opened the block
     * @param token the token
     * @return {@code true} when the block ends before it
     */
    default boolean closes(Token open, Token token) {
        return false;
    }

    /**
     * Whether a function word, first on its line, starts a line of the block that is being read, so that it does not
     * end the block, as a function word otherwise does.
     *
     * @param token the function word
     * @param what  how a message names the block
     * @return {@code true} when it starts a line of the block
     */
    default boolean continues(Token token, String what) {
        return false;
    }
}
