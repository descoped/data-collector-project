package io.descoped.dc.dsl.model.connector;

import io.descoped.dc.api.grammar.Block;
import io.descoped.dc.api.grammar.Code;
import io.descoped.dc.api.grammar.FeatureGrammar;
import io.descoped.dc.api.grammar.Part;
import io.descoped.dc.api.grammar.SlotKind;
import io.descoped.dc.api.grammar.Taken;
import io.descoped.dc.api.grammar.Word;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.dsl.api.ApiFeature;
import io.descoped.dc.dsl.auth.AuthFeature;
import io.descoped.dc.dsl.language.DiagnosticCode;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.Version;

import java.util.ArrayList;
import java.util.List;

/**
 * A connector's words, as its provider gives them in the plug-in API ({@code io.descoped.dc.api.grammar}), in the
 * tables of the language (data-collector-dsl), which the parser and the printer read: each block, word and part as
 * it is, a slot with its name and kind (whether it is hidden is dc's to check, not the grammar's), a repeat separated
 * by {@code ,}, and the one word it may take, {@code auth}'s login line. The connector builds on {@code api}, and on
 * {@code auth} when it takes the login line or a word of it has a slot of the kind {@code login}. Whether the tables keep the rules of a connector is the language's to
 * say ({@code Language}), when the features are made one language.
 */
public final class ConnectorTables {

    private static final String COMMA = ",";

    private ConnectorTables() {
    }

    /**
     * The feature of a connector.
     *
     * @param name    the connector's name
     * @param version its version
     * @param title   its title
     * @param meaning what it reads
     * @param grammar its words
     * @return the feature
     */
    public static Feature feature(String name, FeatureVersion version, String title, String meaning,
                                  FeatureGrammar grammar) {
        List<String> buildsOn = new ArrayList<>(List.of(ApiFeature.NAME));
        List<Feature.Taken> takes = new ArrayList<>();
        for (Taken taken : grammar.takes()) {
            switch (taken.word()) {
                case AUTH -> {
                    if (!buildsOn.contains(AuthFeature.NAME)) {
                        buildsOn.add(AuthFeature.NAME);
                    }
                    takes.add(AuthFeature.loginOf(taken.in(), taken.order()));
                }
            }
        }
        if (!buildsOn.contains(AuthFeature.NAME) && grammar.words().stream()
                .anyMatch(word -> namesALogin(word.follows()))) {
            buildsOn.add(AuthFeature.NAME);
        }
        return Feature.connector(name, new Version(version.major(), version.minor()), title, meaning, buildsOn,
                grammar.blocks().stream().map(ConnectorTables::block)
                        .toList(), grammar.words().stream().map(ConnectorTables::word).toList(), takes,
                grammar.codes().stream().map(ConnectorTables::code).toList());
    }

    // whether the parts, or those they hold, have a slot of the kind login
    private static boolean namesALogin(List<Part> parts) {
        return parts.stream().anyMatch(part -> switch (part) {
            case Part.Slot slot -> slot.kind() == SlotKind.LOGIN;
            case Part.Option(var inner) -> namesALogin(inner);
            case Part.Repeat(var inner) -> namesALogin(inner);
            case Part.Choice(var choices) -> choices.stream().anyMatch(ConnectorTables::namesALogin);
            case Part.Keyword _, Part.Sign _, Part.Opens _ -> false;
        });
    }

    private static io.descoped.dc.dsl.language.Block block(Block block) {
        return new io.descoped.dc.dsl.language.Block(block.name(), block.noun(), block.meaning(), block.sections(),
                block.atLeastOne(), List.of());
    }

    private static io.descoped.dc.dsl.language.Word word(Word word) {
        return new io.descoped.dc.dsl.language.Word(word.word(), word.in(), word.group(), word.order(),
                parts(word.follows()), word.required(), word.repeats(), word.excludes(), word.byDefault(),
                word.meaning(), word.codes(), word.since());
    }

    private static DiagnosticCode code(Code code) {
        return new DiagnosticCode(code.code(), code.meaning());
    }

    private static List<io.descoped.dc.dsl.language.Part> parts(List<Part> parts) {
        return parts.stream().map(ConnectorTables::part).toList();
    }

    private static io.descoped.dc.dsl.language.Part part(Part part) {
        return switch (part) {
            case Part.Keyword(var word) -> new io.descoped.dc.dsl.language.Part.Keyword(word);
            case Part.Sign(var sign) -> new io.descoped.dc.dsl.language.Part.Sign(sign);
            case Part.Slot(var slot, var kind, var role, _) ->
                    new io.descoped.dc.dsl.language.Part.Slot(kind.written(), role, slot);
            case Part.Option(var parts) -> new io.descoped.dc.dsl.language.Part.Option(parts(parts));
            case Part.Choice(var choices) -> new io.descoped.dc.dsl.language.Part.Choice(choices.stream()
                    .map(ConnectorTables::parts).toList());
            case Part.Repeat(var parts) -> new io.descoped.dc.dsl.language.Part.Repeat(parts(parts), COMMA);
            case Part.Opens(var block) -> new io.descoped.dc.dsl.language.Part.Opens(block);
        };
    }
}
