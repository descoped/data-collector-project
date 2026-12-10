package io.descoped.dc.dsl.language;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The features whose words the parser reads, looked up by where a word stands. The language of the built-in
 * features is {@code BuiltIn.LANGUAGE} in the root of this module; an application that has more features (query
 * languages, providers of functions or of signers, fetchers) builds a language of all of them and gives it to the
 * parser.
 * Each word has one owner: no feature defines a word of the core or of another feature, and no feature is named as a
 * word of another, which the constructor checks.
 * A feature that builds on another ({@link Feature#buildsOn()}) may add lines to that feature's blocks, and its own
 * blocks may take named words of it ({@link Feature#takes()}); such a word keeps its owner, and a text that uses it
 * names that feature.
 */
public final class Language {

    /**
     * Where the words of a query stand: the languages of its terms and the names of its slots. Not a block of lines.
     */
    public static final String QUERY = "query";

    /**
     * Where the name of a provider of signers stands, after {@code signed by}.
     */
    public static final String SIGNER = "signer";

    /**
     * Where the name of a provider of fetchers stands, after {@code fetch with}.
     */
    public static final String FETCHER = "fetcher";

    // where a word stands that starts no line of a block
    private static final Set<String> PLACES = Set.of(CoreFeature.VALUE, QUERY, SIGNER, FETCHER);

    private final List<Feature> features;
    private final Set<String> names = new LinkedHashSet<>();
    private final Map<String, Block> blocks = new LinkedHashMap<>();
    private final Map<String, Feature> blockOwners = new LinkedHashMap<>();
    private final Map<String, Map<String, Word>> words = new LinkedHashMap<>();
    private final Map<Word, Feature> owners = new LinkedHashMap<>();
    private final Map<String, Feature> ownerOfWord = new LinkedHashMap<>();
    private final Set<String> reserved = new LinkedHashSet<>();
    private final Set<String> starts;

    /**
     * The features, with their words indexed.
     *
     * @param features the features
     * @throws IllegalArgumentException if two features have one name, a feature defines a word of another, a
     *                                  feature is named as a word of another, a word
     *                                  stands twice in one block, a word stands in a block no feature defines or in a
     *                                  block of a feature its own does not build on, a feature builds on one that is
     *                                  not there, or a block takes a word that is not a word of a feature its own
     *                                  builds on
     */
    public Language(List<Feature> features) {
        this.features = List.copyOf(features);
        for (Feature feature : this.features) {
            if (!names.add(feature.name())) {
                throw new IllegalArgumentException("two features are named " + feature.name());
            }
            feature.blocks().forEach(block -> {
                if (blocks.putIfAbsent(block.name(), block) != null) {
                    throw new IllegalArgumentException("two features define the block " + block.name());
                }
                blockOwners.put(block.name(), feature);
            });
            reserved.addAll(feature.reserved());
        }
        for (Feature feature : this.features) {
            for (String base : feature.buildsOn()) {
                if (!names.contains(base) || base.equals(feature.name())) {
                    throw new IllegalArgumentException(feature.name() + " builds on " + base + ", which is not"
                            + " another feature of the language");
                }
            }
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
                if (!blocks.containsKey(word.in()) && !PLACES.contains(word.in())) {
                    throw new IllegalArgumentException("the word " + word.word() + " stands in " + word.in()
                            + ", which no feature defines");
                }
                Feature blockOwner = blockOwners.get(word.in());
                if (blockOwner != null && blockOwner != feature && blockOwner.kind() != Feature.Kind.CORE
                        && !feature.buildsOn().contains(blockOwner.name())) {
                    throw new IllegalArgumentException("the word " + word.word() + " of " + feature.name()
                            + " stands in " + word.in() + ", a block of " + blockOwner.name() + ", which "
                            + feature.name() + " does not build on");
                }
                index(word, feature);
            }
        }
        for (Feature feature : this.features) {
            Feature owner = ownerOfWord.get(feature.name());
            if (owner != null && owner != feature) {
                throw new IllegalArgumentException("the name of the feature " + feature.name() + " is a word of "
                        + owner.name());
            }
        }
        for (Feature feature : this.features) {
            for (Feature.Taken taken : feature.takes()) {
                Word word = taken.word();
                Feature owner = ownerOfWord.get(word.word());
                if (owner == null || !owner.name().equals(taken.owner()) || !feature.buildsOn().contains(owner.name())) {
                    throw new IllegalArgumentException("the block " + word.in() + " of " + feature.name() + " takes "
                            + word.word() + ", which is not a word of " + taken.owner() + " or of a feature "
                            + feature.name() + " builds on");
                }
                if (blockOwners.get(word.in()) != feature) {
                    throw new IllegalArgumentException(feature.name() + " takes " + word.word() + " into "
                            + word.in() + ", which is not a block of its own");
                }
                index(word, owner);
            }
        }
        Set<String> starting = new LinkedHashSet<>();
        for (Feature feature : this.features) {
            for (Word word : feature.words()) {
                if (blocks.get(word.in()) != null && !word.in().equals(CoreFeature.FILE)) {
                    starting.add(word.word());
                }
            }
        }
        starting.addAll(reserved);
        starts = Set.copyOf(starting);
    }

    // a word where it stands, and its owner
    private void index(Word word, Feature owner) {
        if (words.computeIfAbsent(word.in(), in -> new LinkedHashMap<>()).put(word.word(), word) != null) {
            throw new IllegalArgumentException("the word " + word.word() + " stands twice in " + word.in());
        }
        owners.put(word, owner);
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
     * A feature by its name.
     *
     * @param name the name
     * @return the feature, or {@code null} when the language has none of the name
     */
    public Feature feature(String name) {
        for (Feature feature : features) {
            if (feature.name().equals(name)) {
                return feature;
            }
        }
        return null;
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
     * The feature that defines a block.
     *
     * @param name the name of the block
     * @return the feature, or {@code null} when no feature defines it
     */
    public Feature blockOwner(String name) {
        return blockOwners.get(name);
    }

    /**
     * The feature that owns a word where it stands: the feature that defines it, also where a block of another feature
     * takes it.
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
     * Every word that starts a line of a block, but the file's own, and the words kept for a later version.
     *
     * @return the words
     */
    public Set<String> starts() {
        return starts;
    }

    /**
     * Whether a word, as a query reads it alone, is a name: not a word of a query term ({@code body},
     * {@code json-items}, {@code xml-items}; the name of a query language is a name when no query text follows it),
     * not a word that starts a statement, and not {@code true} or {@code false}. A query that is missing does not take
     * the word of the next statement.
     *
     * @param word the word
     * @return {@code true} when a query reads the word as a name
     */
    public boolean isNameTerm(String word) {
        Word term = word(QUERY, word);
        return (term == null || owner(term).kind() == Feature.Kind.QUERY_LANGUAGE) && !starts.contains(word)
                && !"true".equals(word) && !"false".equals(word);
    }

    /**
     * Whether a name is taken by the language, so that no other feature may have it as its name or its word: a word
     * of a feature, a word kept for a later version, or the name of a feature.
     *
     * @param name the name
     * @return {@code true} when the language has it
     */
    public boolean taken(String name) {
        return ownerOfWord.containsKey(name) || reserved.contains(name) || names.contains(name);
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
