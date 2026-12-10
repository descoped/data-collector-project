package io.descoped.dc.dsl.core;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Where the features give the core their grammar and their printing. The package of a feature is exported for its
 * table and its syntax records, and its grammar and printing are package-private, since their signatures name types of
 * the core, which the module does not export. A feature installs both when its table class loads, through this
 * seam, which only the module's own code can reach; {@code BuiltIn} asks for them by the names of the features.
 * This class names no feature.
 */
public final class Features {

    private static final Map<String, Installed> INSTALLED = new ConcurrentHashMap<>();

    private Features() {
    }

    /**
     * A grammar made for one parser, with what the grammars of the features that build on its feature read of it.
     *
     * @param grammar the grammar the parser is given
     * @param handle  the grammar's own object, which the grammars of the features that build on it take; the parser
     *                never sees it
     */
    public record Built(Grammar grammar, Object handle) {
    }

    /** Makes the grammar of a feature for one parser. */
    @FunctionalInterface
    public interface Maker {

        /**
         * The grammar of the feature for a parser.
         *
         * @param parser  the parser the grammar reads through
         * @param handles the handles of the grammars made so far, by the name of their feature, in the order of the
         *                features
         * @return the grammar
         */
        Built make(Parser parser, Map<String, Object> handles);
    }

    private record Installed(Maker maker, FeaturePrinting printing) {
    }

    /**
     * Installs the grammar and the printing of a feature; installing a feature again replaces what it installed.
     *
     * @param feature  the name of the feature
     * @param maker    makes its grammar
     * @param printing its printing
     */
    public static void install(String feature, Maker maker, FeaturePrinting printing) {
        INSTALLED.put(feature, new Installed(maker, printing));
    }

    /**
     * The grammars of the features for a parser, each made after those before it.
     *
     * @param parser   the parser they read through
     * @param features the names of the features, those a feature builds on first
     * @return the grammars by the name of their feature, in that order
     * @throws IllegalStateException if a feature has not installed itself
     */
    public static Map<String, Grammar> grammars(Parser parser, List<String> features) {
        Map<String, Grammar> grammars = new LinkedHashMap<>();
        Map<String, Object> handles = new LinkedHashMap<>();
        for (String feature : features) {
            Built built = installed(feature).maker().make(parser, handles);
            grammars.put(feature, built.grammar());
            handles.put(feature, built.handle());
        }
        return grammars;
    }

    /**
     * The printings of the features.
     *
     * @param features the names of the features
     * @return their printings, in that order
     * @throws IllegalStateException if a feature has not installed itself
     */
    public static List<FeaturePrinting> printings(List<String> features) {
        return features.stream().map(feature -> installed(feature).printing()).toList();
    }

    private static Installed installed(String feature) {
        Installed installed = INSTALLED.get(feature);
        if (installed == null) {
            throw new IllegalStateException("the feature " + feature + " has not installed its grammar and printing");
        }
        return installed;
    }
}
