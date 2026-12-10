package io.descoped.dc.api.grammar;

import java.util.List;

/**
 * The words a connector brings to the text language: its blocks, its words, the words of dc's its blocks take, and
 * the codes of the diagnostics it gives. dc makes the word of its function, the connector's name, and puts it first.
 *
 * @param blocks its blocks: the first is the block of its function
 * @param words  its words, each in one of its blocks
 * @param takes  the words of dc's its blocks take
 * @param codes  the codes its {@code check} gives
 */
public record FeatureGrammar(List<Block> blocks, List<Word> words, List<Taken> takes, List<Code> codes) {

    /**
     * Creates the grammar, with unmodifiable copies of its lists.
     *
     * @param blocks the blocks
     * @param words  the words
     * @param takes  the taken words
     * @param codes  the codes
     * @throws NullPointerException if a list or an element is {@code null}
     */
    public FeatureGrammar {
        blocks = List.copyOf(blocks);
        words = List.copyOf(words);
        takes = List.copyOf(takes);
        codes = List.copyOf(codes);
    }
}
