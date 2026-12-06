package io.descoped.dc.dsl.language;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The features whose words the parser reads, the core and {@code api}, looked up by where a word stands. Each word
 * has one owner: no feature takes a word of the core or of another feature, which the constructor checks.
 */
public final class Language {

    /**
     * The features the parser reads: the core and {@code api}.
     */
    public static final Language BUILT_IN = new Language(List.of(CoreFeature.FEATURE, ApiFeature.FEATURE));

    private final List<Feature> features;
    private final Map<String, Block> blocks = new LinkedHashMap<>();
    private final Map<String, Map<String, Word>> words = new LinkedHashMap<>();
    private final Map<Word, Feature> owners = new LinkedHashMap<>();
    private final Map<String, Feature> ownerOfWord = new LinkedHashMap<>();
    private final Set<String> reserved = new LinkedHashSet<>();

    /**
     * The features, with their words indexed.
     *
     * @param features the features
     * @throws IllegalArgumentException if two features have one name, a feature takes a word of another, a word
     *                                  stands twice in one block, or a word stands in a block no feature defines
     */
    public Language(List<Feature> features) {
        this.features = List.copyOf(features);
        Set<String> names = new LinkedHashSet<>();
        for (Feature feature : this.features) {
            if (!names.add(feature.name())) {
                throw new IllegalArgumentException("two features are named " + feature.name());
            }
            feature.blocks().forEach(block -> {
                if (blocks.putIfAbsent(block.name(), block) != null) {
                    throw new IllegalArgumentException("two features define the block " + block.name());
                }
            });
            reserved.addAll(feature.reserved());
        }
        for (Feature feature : this.features) {
            for (Word word : feature.words()) {
                Feature owner = ownerOfWord.putIfAbsent(word.word(), feature);
                if (owner != null && owner != feature) {
                    throw new IllegalArgumentException("the word " + word.word() + " of " + feature.name()
                            + " is a word of " + owner.name());
                }
                if (reserved.contains(word.word())) {
                    throw new IllegalArgumentException("the word " + word.word() + " of " + feature.name()
                            + " is kept for later");
                }
                if (!blocks.containsKey(word.in()) && !word.in().equals(CoreFeature.VALUE)
                        && !word.in().equals(ApiFeature.QUERY)) {
                    throw new IllegalArgumentException("the word " + word.word() + " stands in " + word.in()
                            + ", which no feature defines");
                }
                if (words.computeIfAbsent(word.in(), in -> new LinkedHashMap<>()).put(word.word(), word) != null) {
                    throw new IllegalArgumentException("the word " + word.word() + " stands twice in " + word.in());
                }
                owners.put(word, feature);
            }
        }
    }

    /**
     * The features.
     *
     * @return the features
     */
    public List<Feature> features() {
        return features;
    }

    /**
     * A word where it stands.
     *
     * @param in   the block, or {@code query} or {@code value}
     * @param word the word
     * @return the word, or {@code null} when it does not stand there
     */
    public Word word(String in, String word) {
        Map<String, Word> inBlock = words.get(in);
        return inBlock == null ? null : inBlock.get(word);
    }

    /**
     * The words that stand in a block, or in {@code query} or {@code value}, in the order of the features' tables.
     *
     * @param in the block
     * @return the words
     */
    public List<Word> words(String in) {
        Map<String, Word> inBlock = words.get(in);
        return inBlock == null ? List.of() : List.copyOf(inBlock.values());
    }

    /**
     * Every word of the features, each once, in the order of their tables.
     *
     * @return the words
     */
    public Set<String> allWords() {
        return Collections.unmodifiableSet(ownerOfWord.keySet());
    }

    /**
     * A block.
     *
     * @param name the name of the block
     * @return the block, or {@code null}
     */
    public Block block(String name) {
        return blocks.get(name);
    }

    /**
     * The feature that owns a word where it stands.
     *
     * @param word the word
     * @return the feature
     */
    public Feature owner(Word word) {
        return owners.get(word);
    }

    /**
     * The feature that owns a word, wherever it stands.
     *
     * @param word the word
     * @return the feature, or {@code null} when no feature has the word
     */
    public Feature ownerOf(String word) {
        return ownerOfWord.get(word);
    }

    /**
     * The words kept for a later version, which no statement may start with yet.
     *
     * @return the words
     */
    public Set<String> reserved() {
        return Collections.unmodifiableSet(reserved);
    }

    /**
     * The words of a group in a block, in order: the words of a step in a request, for example.
     *
     * @param in    the block
     * @param group the group
     * @return the words
     */
    public List<String> group(String in, String group) {
        List<String> found = new ArrayList<>();
        for (Word word : words(in)) {
            if (word.group().equals(group)) {
                found.add(word.word());
            }
        }
        return found;
    }
}
