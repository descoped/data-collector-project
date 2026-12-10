package io.descoped.dc.dsl.language;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A feature of the language as the JSON document tools read: what an editor needs to complete the next word, show
 * what a word means and check a text as it is typed. It is written from the tables of the feature, never by hand, and
 * its form is the JSON Schema {@code docs/language/feature.schema.json}. The members, in this order:
 *
 * <ul>
 *     <li>{@code feature}, {@code version} (as a {@code uses} line writes it: {@code 1}, {@code 1.2}), {@code kind}
 *     ({@code core}, {@code domain}, {@code query-language}, {@code functions}, {@code signers}, {@code fetcher} or
 *     {@code connector}),
 *     {@code title} and {@code meaning};</li>
 *     <li>{@code buildsOn}, only for a feature that builds on others: their names;</li>
 *     <li>{@code blocks}: each block it defines, with {@code name}, {@code noun}, {@code meaning}, {@code sections}
 *     (its lines' sections, in order), {@code atLeastOne} (the group of words it has one of at least, or
 *     {@code null}) and {@code entry} (what a line is when its lines are entries, else empty);</li>
 *     <li>{@code slots}: each kind of slot it defines, with {@code kind} and {@code meaning};</li>
 *     <li>{@code words}: each word where it stands, with {@code word}, {@code in}, {@code group}, {@code order} (the
 *     index of its section in its block), {@code follows} (the parts that follow it, in order), {@code required},
 *     {@code repeats}, {@code excludes}, {@code default} (or {@code null}), {@code meaning} and {@code codes}, and
 *     {@code since}, the minor of the feature the word came in, only when it is not the first;</li>
 *     <li>{@code takes}, only for a feature whose blocks take words of the features it builds on: each such word
 *     where it stands, in the form of {@code words}, with {@code owner}, the feature that defines it, first;</li>
 *     <li>{@code reserved}: the words kept for a later version;</li>
 *     <li>{@code queries}, for a query language only: {@code gives}, {@code readsInput}, {@code takesBindings} and
 *     {@code splits};</li>
 *     <li>{@code functions}, for a provider of functions only: each with {@code name}, {@code meaning},
 *     {@code arguments} ({@code name}, {@code type}, {@code meaning}) and {@code gives};</li>
 *     <li>{@code signers}, for a provider of signers only: each with {@code name}, {@code meaning},
 *     {@code arguments} ({@code name}, {@code type}, {@code meaning}) and {@code headers}, the names of the headers it
 *     adds;</li>
 *     <li>{@code options}, for a fetcher only: each with {@code name}, {@code type}, {@code meaning} and
 *     {@code required};</li>
 *     <li>{@code codes}: each code of a diagnostic it can give, with {@code code} and {@code meaning}.</li>
 * </ul>
 *
 * <p>A part of what follows a word is an object of one member that names its kind: <code>{"keyword": "jwt"}</code>,
 * <code>{"sign": "="}</code>, <code>{"slot": "name", "role": "..."}</code> (with {@code "name"}, the slot's name, in a
 * word of a connector), <code>{"option": [parts]}</code>,
 * <code>{"choice": [[parts], [parts]]}</code>, <code>{"repeat": [parts], "separator": ","}</code> or
 * <code>{"opens": "feed"}</code>.
 */
public final class FeatureDocument {

    private FeatureDocument() {
    }

    /**
     * The name of the file of a feature's document: its name and its version, {@code api-1.json}.
     *
     * @param feature the feature
     * @return the name of the file
     */
    public static String fileName(Feature feature) {
        return feature.name() + "-" + feature.version().written() + ".json";
    }

    /**
     * The document of a feature.
     *
     * @param feature the feature
     * @return the JSON text, ending with a line feed
     */
    public static String json(Feature feature) {
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("feature", feature.name());
        document.put("version", feature.version().written());
        document.put("kind", feature.kind().written());
        document.put("title", feature.title());
        document.put("meaning", feature.meaning());
        if (!feature.buildsOn().isEmpty()) {
            document.put("buildsOn", feature.buildsOn());
        }
        document.put("blocks", feature.blocks().stream().map(FeatureDocument::block).toList());
        document.put("slots", feature.slots().stream().map(FeatureDocument::slot).toList());
        document.put("words", feature.words().stream().map(FeatureDocument::word).toList());
        if (!feature.takes().isEmpty()) {
            document.put("takes", feature.takes().stream().map(taken -> {
                Map<String, Object> object = new LinkedHashMap<>();
                object.put("owner", taken.owner());
                object.putAll(word(taken.word()));
                return object;
            }).toList());
        }
        document.put("reserved", feature.reserved());
        if (feature.queries() != null) {
            document.put("queries", queries(feature.queries()));
        }
        if (feature.kind() == Feature.Kind.FUNCTIONS) {
            document.put("functions", feature.functions().stream().map(FeatureDocument::function).toList());
        }
        if (feature.kind() == Feature.Kind.SIGNERS) {
            document.put("signers", feature.signers().stream().map(FeatureDocument::signer).toList());
        }
        if (feature.kind() == Feature.Kind.FETCHER) {
            document.put("options", feature.options().stream().map(FeatureDocument::option).toList());
        }
        document.put("codes", feature.codes().stream().map(FeatureDocument::code).toList());
        return Json.write(document);
    }

    private static Map<String, Object> block(Block block) {
        Map<String, Object> object = new LinkedHashMap<>();
        object.put("name", block.name());
        object.put("noun", block.noun());
        object.put("meaning", block.meaning());
        object.put("sections", block.sections());
        object.put("atLeastOne", block.atLeastOne());
        object.put("entry", parts(block.entry()));
        return object;
    }

    private static Map<String, Object> slot(SlotKind slot) {
        Map<String, Object> object = new LinkedHashMap<>();
        object.put("kind", slot.kind());
        object.put("meaning", slot.meaning());
        return object;
    }

    private static Map<String, Object> word(Word word) {
        Map<String, Object> object = new LinkedHashMap<>();
        object.put("word", word.word());
        object.put("in", word.in());
        object.put("group", word.group());
        object.put("order", word.order());
        object.put("follows", parts(word.follows()));
        object.put("required", word.required());
        object.put("repeats", word.repeats());
        object.put("excludes", word.excludes());
        object.put("default", word.byDefault());
        object.put("meaning", word.meaning());
        object.put("codes", word.codes());
        if (word.since() > 0) {
            object.put("since", word.since());
        }
        return object;
    }

    private static List<Object> parts(List<Part> parts) {
        List<Object> list = new ArrayList<>();
        for (Part part : parts) {
            list.add(part(part));
        }
        return list;
    }

    private static Map<String, Object> part(Part part) {
        Map<String, Object> object = new LinkedHashMap<>();
        switch (part) {
            case Part.Keyword(var word) -> object.put("keyword", word);
            case Part.Sign(var sign) -> object.put("sign", sign);
            case Part.Slot(var kind, var role, var name) -> {
                object.put("slot", kind);
                object.put("role", role);
                if (name != null) {
                    object.put("name", name);
                }
            }
            case Part.Option(var parts) -> object.put("option", parts(parts));
            case Part.Choice(var choices) -> object.put("choice", choices.stream().map(FeatureDocument::parts)
                    .toList());
            case Part.Repeat(var parts, var separator) -> {
                object.put("repeat", parts(parts));
                object.put("separator", separator);
            }
            case Part.Opens(var block) -> object.put("opens", block);
        }
        return object;
    }

    private static Map<String, Object> queries(Feature.Queries queries) {
        Map<String, Object> object = new LinkedHashMap<>();
        object.put("gives", queries.gives());
        object.put("readsInput", queries.readsInput());
        object.put("takesBindings", queries.takesBindings());
        object.put("splits", queries.splits());
        return object;
    }

    private static Map<String, Object> function(FeatureFunction function) {
        Map<String, Object> object = new LinkedHashMap<>();
        object.put("name", function.name());
        object.put("meaning", function.meaning());
        object.put("arguments", function.arguments().stream().map(argument -> {
            Map<String, Object> written = new LinkedHashMap<>();
            written.put("name", argument.name());
            written.put("type", argument.type());
            written.put("meaning", argument.meaning());
            return written;
        }).toList());
        object.put("gives", function.gives());
        return object;
    }

    private static Map<String, Object> signer(FeatureSigner signer) {
        Map<String, Object> object = new LinkedHashMap<>();
        object.put("name", signer.name());
        object.put("meaning", signer.meaning());
        object.put("arguments", signer.arguments().stream().map(argument -> {
            Map<String, Object> written = new LinkedHashMap<>();
            written.put("name", argument.name());
            written.put("type", argument.type());
            written.put("meaning", argument.meaning());
            return written;
        }).toList());
        object.put("headers", signer.headers());
        return object;
    }

    private static Map<String, Object> option(FeatureOption option) {
        Map<String, Object> object = new LinkedHashMap<>();
        object.put("name", option.name());
        object.put("type", option.type());
        object.put("meaning", option.meaning());
        object.put("required", option.required());
        return object;
    }

    private static Map<String, Object> code(DiagnosticCode code) {
        Map<String, Object> object = new LinkedHashMap<>();
        object.put("code", code.code());
        object.put("meaning", code.meaning());
        return object;
    }
}
