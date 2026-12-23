package io.descoped.dc.dsl.language;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The features whose words the parser reads, looked up by where a word stands. The language of the built-in
 * features is {@code BuiltIn.LANGUAGE} in the root of this module; an application that has more features (query
 * languages, function and signer providers, fetchers) builds a language of all of them and gives it to the
 * parser.
 * Each word has one owner: no feature defines a word of the core or of another feature, and no feature is named as a
 * word of another, which the constructor checks. A connector's own words are the exception: they are scoped to its own
 * blocks, where no other feature's word stands but those it takes, so they are not words of the language as a whole;
 * two connectors may share one, and one may be a word of another feature or a reserved word. A connector's name, the
 * word of its function, is a word of the language as every feature's name is. The rules of a connector's tables are
 * checked here too ({@link #connector(Feature)}).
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
     * Where the name of a signer provider stands, after {@code signed by}.
     */
    public static final String SIGNER = "signer";

    /**
     * Where the name of a provider of fetchers stands, after {@code fetch with}.
     */
    public static final String FETCHER = "fetcher";

    // where a word stands that starts no line of a block
    private static final Set<String> PLACES = Set.of(CoreFeature.VALUE, QUERY, SIGNER, FETCHER);

    // what a connector's tables may hold: the kinds of slot and the signs one grammar reads, and its words' form
    private static final Set<String> SLOT_KINDS = new LinkedHashSet<>(List.of("name", "data-name", "string", "number",
            "duration", "value", "login"));
    // the kind of slot that names a login of auth, which a connector with one builds on
    private static final String LOGIN_SLOT = "login";
    private static final Set<String> SIGNS = Set.of("=", "(", ")");
    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_-]*");
    // the features a connector builds on and takes from, by name: the language names no feature's class
    private static final String API = "api";
    private static final String AUTH = "auth";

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
     *                                  not there, a block takes a word that is not a word of a feature its own
     *                                  builds on, or a connector's tables break a rule of a connector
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
            if (feature.kind() == Feature.Kind.CONNECTOR) {
                connector(feature);
            }
        }
        for (Feature feature : this.features) {
            for (Word word : feature.words()) {
                if (scoped(feature, word)) {
                    index(word, feature);
                    continue;
                }
                Feature owner = ownerOfWord.putIfAbsent(word.word(), feature);
                if (owner != null && owner != feature) {
                    throw new IllegalArgumentException("the keyword " + word.word() + " of " + feature.name()
                            + " is a keyword of " + owner.name());
                }
                if (reserved.contains(word.word())) {
                    throw new IllegalArgumentException("the keyword " + word.word() + " of " + feature.name()
                            + " is reserved");
                }
                if (!blocks.containsKey(word.in()) && !PLACES.contains(word.in())) {
                    throw new IllegalArgumentException("the keyword " + word.word() + " appears in " + word.in()
                            + ", which no feature defines");
                }
                Feature blockOwner = blockOwners.get(word.in());
                if (blockOwner != null && blockOwner != feature && blockOwner.kind() != Feature.Kind.CORE
                        && !feature.buildsOn().contains(blockOwner.name())) {
                    throw new IllegalArgumentException("the keyword " + word.word() + " of " + feature.name()
                            + " appears in " + word.in() + ", a block of " + blockOwner.name() + ", which "
                            + feature.name() + " does not build on");
                }
                index(word, feature);
            }
        }
        for (Feature feature : this.features) {
            Feature owner = ownerOfWord.get(feature.name());
            if (owner != null && owner != feature) {
                throw new IllegalArgumentException("the name of the feature " + feature.name() + " is a keyword of "
                        + owner.name());
            }
        }
        for (Feature feature : this.features) {
            for (Feature.Taken taken : feature.takes()) {
                Word word = taken.word();
                Feature owner = ownerOfWord.get(word.word());
                if (owner == null || !owner.name().equals(taken.owner()) || !feature.buildsOn().contains(owner.name())) {
                    throw new IllegalArgumentException("the block " + word.in() + " of " + feature.name() + " takes "
                            + word.word() + ", which is not a keyword of " + taken.owner() + " or of a feature "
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
                if (blocks.get(word.in()) != null && !word.in().equals(CoreFeature.FILE) && !scoped(feature, word)) {
                    starting.add(word.word());
                }
            }
        }
        starting.addAll(reserved);
        starts = Set.copyOf(starting);
    }

    // a word of a connector in a block of its own, which no other feature's word meets
    private static boolean scoped(Feature feature, Word word) {
        return feature.kind() == Feature.Kind.CONNECTOR && !word.in().equals(CoreFeature.SPECIFICATION);
    }

    /**
     * The rules of a connector's tables, which let one grammar read every connector by its next token alone:
     * <ul>
     *     <li>it builds on {@code api}, its name is a name of the language, and it keeps no word for later;</li>
     *     <li>its first block is named as the connector and is the block of its function; every other is named
     *     {@code <name>-<block>}, and none is a block of entries;</li>
     *     <li>its one word in the specification is its name, the word of its function, and its other words stand in
     *     its own blocks;</li>
     *     <li>a slot is of the kind {@code name}, {@code data-name}, {@code string}, {@code number}, {@code duration},
     *     {@code value} or {@code login}, and has a name of the language, unique among the slots of its word; a
     *     connector with a slot of the kind {@code login}, which names a login of {@code auth}, builds on
     *     {@code auth};</li>
     *     <li>a sign is {@code =}, {@code (} or {@code )};</li>
     *     <li>an option starts with a keyword or a sign; the alternatives of a choice start with a keyword each, or
     *     with a slot or a repeat that starts with one, at most one alternative; and the keywords and signs that
     *     options and alternatives start with are different within a word, so what a text wrote is told by them
     *     alone;</li>
     *     <li>a repeat, separated by {@code ,}, starts with a keyword or a slot, and holds only keywords, signs and
     *     slots, one slot at least, so each time fills each of its slots once;</li>
     *     <li>the block a word opens is its last part, outside an option, a choice and a repeat, and is a block of
     *     the connector other than its function's; no block opens itself, through others or not;</li>
     *     <li>it takes no word but {@code auth}'s login line, into the block of its function;</li>
     *     <li>its codes are {@code <name>.<words>}, and a word names its own codes or dc's {@code syntax.*},
     *     {@code spec.*} and {@code connector.*}.</li>
     * </ul>
     *
     * @param feature the connector
     * @throws IllegalArgumentException if a rule is broken
     */
    private void connector(Feature feature) {
        String name = feature.name();
        if (!feature.buildsOn().contains(API) || !NAME.matcher(name).matches() || !feature.reserved().isEmpty()) {
            throw refused(feature, "builds on api, has a name of the language and reserves no keyword");
        }
        if (feature.blocks().isEmpty() || !feature.blocks().getFirst().name().equals(name)) {
            throw refused(feature, "has the block of its function first, named as the connector");
        }
        for (Block block : feature.blocks().subList(1, feature.blocks().size())) {
            if (!block.name().startsWith(name + "-")) {
                throw refused(feature, "names every other block " + name + "-<block>, not " + block.name());
            }
        }
        for (Block block : feature.blocks()) {
            if (!block.entry().isEmpty()) {
                throw refused(feature, "has no block of entries, as " + block.name() + " is");
            }
        }
        Map<String, Set<String>> opens = new LinkedHashMap<>();
        Set<String> codes = new LinkedHashSet<>();
        for (DiagnosticCode code : feature.codes()) {
            if (!code.code().startsWith(name + ".")) {
                throw refused(feature, "declares its own codes, " + name + ".<words>, not " + code.code());
            }
            codes.add(code.code());
        }
        for (Word word : feature.words()) {
            if (word.in().equals(CoreFeature.SPECIFICATION)) {
                if (!word.word().equals(name) || word != feature.words().getFirst()) {
                    throw refused(feature, "has one keyword in the specification, its name, which dc creates");
                }
                continue;
            }
            if (blockOwners.get(word.in()) != feature) {
                throw refused(feature, "has its keywords in its own blocks, and " + word.word() + " appears in "
                        + word.in());
            }
            for (String code : word.codes()) {
                if (!codes.contains(code) && !code.startsWith("syntax.") && !code.startsWith("spec.")
                        && !code.startsWith("connector.")) {
                    throw refused(feature, "names its own codes and dc's for its keywords, and " + word.word()
                            + " names " + code);
                }
            }
            parts(feature, word, word.follows(), new LinkedHashSet<>(), new LinkedHashSet<>(), false, true);
            Part last = word.follows().isEmpty() ? null : word.follows().getLast();
            if (last instanceof Part.Opens(var block)) {
                opens.computeIfAbsent(word.in(), in -> new LinkedHashSet<>()).add(block);
            }
        }
        for (Feature.Taken taken : feature.takes()) {
            if (!taken.owner().equals(AUTH) || !taken.word().word().equals(AUTH) || !taken.word().in().equals(name)) {
                throw refused(feature, "takes no keyword but auth's login line, into the block of its function");
            }
        }
        for (String block : opens.keySet()) {
            opensNoCycle(feature, block, opens, new LinkedHashSet<>());
        }
    }

    // the parts of a connector's word, by the rules of connector(Feature)
    private void parts(Feature feature, Word word, List<Part> parts, Set<String> slots, Set<String> marks,
                       boolean inRepeat, boolean top) {
        for (int i = 0; i < parts.size(); i++) {
            Part part = parts.get(i);
            switch (part) {
                case Part.Keyword(var keyword) -> {
                    if (!NAME.matcher(keyword).matches()) {
                        throw refused(feature, "writes its keywords as names, not " + keyword);
                    }
                }
                case Part.Sign(var sign) -> {
                    if (!SIGNS.contains(sign)) {
                        throw refused(feature, "writes the signs =, ( and ), not " + sign + " in " + word.word());
                    }
                }
                case Part.Slot(var kind, _, var slot) -> {
                    if (!SLOT_KINDS.contains(kind)) {
                        throw refused(feature, "has slots of the kinds " + SLOT_KINDS + ", not " + kind + " in "
                                + word.word());
                    }
                    if (kind.equals(LOGIN_SLOT) && !feature.buildsOn().contains(AUTH)) {
                        throw refused(feature, "builds on auth, since " + word.word() + " has a slot of the kind"
                                + " login");
                    }
                    if (slot == null || !NAME.matcher(slot).matches() || !slots.add(slot)) {
                        throw refused(feature, "names every slot of a keyword once, and " + word.word() + " has a slot "
                                + (slot == null ? "without a name" : "named " + slot + " twice or not as a name"));
                    }
                }
                case Part.Option(var inner) -> {
                    if (inner.isEmpty() || !(inner.getFirst() instanceof Part.Keyword
                            || inner.getFirst() instanceof Part.Sign)) {
                        throw refused(feature, "starts an option with a keyword or a sign, in " + word.word());
                    }
                    mark(feature, word, inner.getFirst(), marks);
                    parts(feature, word, inner, slots, marks, inRepeat, false);
                }
                case Part.Choice(var choices) -> {
                    Set<String> first = new LinkedHashSet<>();
                    int bySlot = 0;
                    for (List<Part> choice : choices) {
                        if (choice.isEmpty()) {
                            throw refused(feature, "has no empty alternative, in " + word.word());
                        }
                        switch (choice.getFirst()) {
                            case Part.Keyword(var keyword) -> {
                                if (!first.add(keyword)) {
                                    throw refused(feature, "starts the alternatives of a choice with different"
                                            + " keywords, in " + word.word());
                                }
                                mark(feature, word, choice.getFirst(), marks);
                            }
                            case Part.Slot _ -> bySlot++;
                            case Part.Repeat(var inner, _) when !inner.isEmpty()
                                    && inner.getFirst() instanceof Part.Slot -> bySlot++;
                            default -> throw refused(feature, "starts an alternative of a choice with a keyword, a"
                                    + " slot or a repeat that starts with a slot, in " + word.word());
                        }
                        parts(feature, word, choice, slots, marks, inRepeat, false);
                    }
                    if (bySlot > 1 || choices.size() < 2) {
                        throw refused(feature, "has two alternatives in a choice at least, at most one that starts"
                                + " with a slot, in " + word.word());
                    }
                }
                case Part.Repeat(var inner, var separator) -> {
                    if (inRepeat || inner.isEmpty() || !",".equals(separator)
                            || !(inner.getFirst() instanceof Part.Keyword || inner.getFirst() instanceof Part.Slot)
                            || !inner.stream().allMatch(each -> each instanceof Part.Keyword
                            || each instanceof Part.Sign || each instanceof Part.Slot)
                            || inner.stream().noneMatch(Part.Slot.class::isInstance)) {
                        throw refused(feature, "starts a repeat with a keyword or a slot, separates it by a comma"
                                + " and holds only keywords, signs and slots in it, one slot at least, in "
                                + word.word());
                    }
                    parts(feature, word, inner, slots, marks, true, false);
                }
                case Part.Opens(var block) -> {
                    Feature owner = blockOwners.get(block);
                    if (!top || i != parts.size() - 1 || owner != feature || block.equals(feature.name())) {
                        throw refused(feature, "opens a block of its own, but its function's, as the last part of a"
                                + " keyword, in " + word.word());
                    }
                }
            }
        }
    }

    // the keyword or the sign an option or an alternative starts with, which tells that the text wrote it: different
    // within a word
    private static void mark(Feature feature, Word word, Part first, Set<String> marks) {
        String mark = switch (first) {
            case Part.Keyword(var keyword) -> keyword;
            case Part.Sign(var sign) -> sign;
            default -> throw new IllegalStateException("an option or an alternative that starts with " + first);
        };
        if (!marks.add(mark)) {
            throw refused(feature, "starts its options and alternatives with different keywords and signs, and "
                    + word.word() + " starts two with " + mark);
        }
    }

    // no block of a connector opens itself, through others or not
    private static void opensNoCycle(Feature feature, String block, Map<String, Set<String>> opens,
                                     Set<String> path) {
        if (!path.add(block)) {
            throw refused(feature, "has no block that opens itself, as " + block + " does");
        }
        for (String next : opens.getOrDefault(block, Set.of())) {
            opensNoCycle(feature, next, opens, path);
        }
        path.remove(block);
    }

    private static IllegalArgumentException refused(Feature feature, String rule) {
        return new IllegalArgumentException("the connector " + feature.name() + " breaks a rule of a connector: it "
                + rule);
    }

    // a word where it stands, and its owner
    private void index(Word word, Feature owner) {
        if (words.computeIfAbsent(word.in(), in -> new LinkedHashMap<>()).put(word.word(), word) != null) {
            throw new IllegalArgumentException("the keyword " + word.word() + " appears twice in " + word.in());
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
