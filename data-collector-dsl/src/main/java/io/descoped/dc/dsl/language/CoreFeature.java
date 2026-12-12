package io.descoped.dc.dsl.language;

import java.util.List;

import static io.descoped.dc.dsl.language.Part.opens;
import static io.descoped.dc.dsl.language.Part.repeat;
import static io.descoped.dc.dsl.language.Part.sign;
import static io.descoped.dc.dsl.language.Part.slot;
import static io.descoped.dc.dsl.language.WordBuilder.word;

/**
 * The core of the language, {@code core 1}: what every text is, whatever it collects. The characters and tokens, the
 * file, how a statement and a block are written, values, parameters, the topic and the {@code uses} line, and the
 * rules of conformance. It knows no HTTP, no feed and no query language: those are features.
 */
public final class CoreFeature {

    /**
     * The name of the core, which a text never names on its {@code uses} line.
     */
    public static final String NAME = "core";

    /**
     * The version of the core.
     */
    public static final Version VERSION = Version.of(1);

    /**
     * The block of the whole text.
     */
    public static final String FILE = "file";

    /**
     * The block of the specification.
     */
    public static final String SPECIFICATION = "specification";

    /**
     * The place of a value: a word in it starts a value.
     */
    public static final String VALUE = "value";

    /**
     * The word that names the features a text uses.
     */
    public static final String USES = "uses";

    /**
     * The group of the words that start a function: the specification has at least one.
     */
    public static final String FUNCTION_GROUP = "function";

    private static final String HEADER = "header";

    /**
     * The core.
     */
    public static final Feature FEATURE = new Feature(NAME, VERSION, Feature.Kind.CORE, "The core",
            "What every text is, whatever it collects: the characters and tokens, the file, how a statement and a"
                    + " block are written, values, parameters, the topic and the uses line. It knows no HTTP, no"
                    + " feed and no query language.",
            List.of(), null,
            List.of(
                    new Block(FILE, "the file", "A text: one specification, and the comments and blank lines"
                            + " around it.", List.of("the specification"), null, List.of()),
                    new Block(SPECIFICATION, "the specification", "What a specification is: its uses line first,"
                            + " then its headers, then its functions, at least one; the features give the words of"
                            + " its headers and of its functions.", List.of("the uses line", "the headers",
                            "the functions"), FUNCTION_GROUP, List.of())),
            List.of(
                    new SlotKind("name", "A name: an ASCII letter or _, then ASCII letters, digits, _ and -."),
                    new SlotKind("data-name", "A name another system reads, of a header, a claim, a part or an"
                            + " entry: a name, or a string of plain text that is not empty and holds no control"
                            + " character."),
                    new SlotKind("string", "A string \"...\": text with ${name} and ${provider.function(...)} in it;"
                            + " the escapes are \\\", \\\\, \\$, \\n, \\r and \\t."),
                    new SlotKind("raw", "A raw literal '...': a query, the name of a setting or of a secret, or a"
                            + " text argument of a call; nothing in it is an escape, and a ' in it is written ''."),
                    new SlotKind("number", "A whole number, from the smallest to the largest long; a - before it"
                            + " makes it negative."),
                    new SlotKind("duration", "A whole number and a unit, ms, s, m or h, without a space: 15s."),
                    new SlotKind("value", "A string, a whole number, true, false, setting '...', secret '...', or a"
                            + " call of a function of a provider, provider.function(argument, ...)."),
                    new SlotKind("call-argument", "An argument of a call: a name, a raw literal, a whole number,"
                            + " true, false or setting '...'; never another call."),
                    new SlotKind("function", "The name of a function of a provider."),
                    new SlotKind("version", "A version: a major, and a . and a minor when the minor is not 0, such"
                            + " as 1 or 1.2.")),
            List.of(
                    word(SPECIFICATION, FILE, SPECIFICATION, 0).required().once()
                            .follows(slot("name", "the id of the specification"),
                                    slot("string", "its name, for people; plain text"), opens(SPECIFICATION))
                            .means("The specification: its id, its name, and its lines in a block. A file holds"
                                    + " one.")
                            .codes("syntax.second-specification", "syntax.after-end").build(),
                    word(USES, SPECIFICATION, USES, 0).required().once()
                            .follows(repeat(slot("name", "a feature"), slot("version", "the version of it the text"
                                    + " is written for")))
                            .means("The features the text uses, each with its version; the first line of the"
                                    + " specification. The core is never named: every text is the core.")
                            .codes(SpecCodes.MISSING_USES, SpecCodes.DUPLICATE_FEATURE, SpecCodes.CORE_NAMED,
                                    SpecCodes.UNKNOWN_FEATURE, SpecCodes.UNKNOWN_VERSION, SpecCodes.LATER_WORD)
                            .build(),
                    word("topic", SPECIFICATION, HEADER, 1).required().once()
                            .follows(slot("string", "the topic, which the parameters fill in"))
                            .means("The topic the run publishes to.")
                            .codes("model.blank-text").build(),
                    word("parameter", SPECIFICATION, HEADER, 1)
                            .follows(slot("name", "the name of the parameter"), sign("="),
                                    slot("value", "its default"))
                            .means("A value a task may give, with its default; every function sees it.")
                            .codes("model.duplicate-parameter", "variable.unknown-parameter",
                                    "variable.parameter-type").build(),
                    word("setting", VALUE, VALUE, 0)
                            .follows(slot("raw", "the name of the setting; the worker reads the key"
                                    + " data.collector.settings.<name>"))
                            .means("The value of a setting of the worker's configuration, as text, or nothing"
                                    + " when it is not set; for what is not secret.").build(),
                    word("secret", VALUE, VALUE, 0)
                            .follows(slot("raw", "the name of the secret in the worker's secrets provider"))
                            .means("A secret of the worker's secrets provider, as text: read into guarded memory"
                                    + " where a text is filled in, and secret wherever it goes. A value, never an"
                                    + " argument of a call.")
                            .codes("model.blank-text").build(),
                    word("true", VALUE, VALUE, 0).means("The boolean true.").build(),
                    word("false", VALUE, VALUE, 0).means("The boolean false.").build()),
            List.of(),
            List.of("delay", "backoff", "if", "else", "poll", "fragment", "use"),
            List.of(),
            List.of(), List.of(), List.of(
                    new DiagnosticCode("syntax.unexpected-character", "A character that starts no token, such as"
                            + " #, or a $ outside a string."),
                    new DiagnosticCode("syntax.unclosed-string", "A string whose closing \" is missing before the"
                            + " end of its line."),
                    new DiagnosticCode("syntax.unclosed-literal", "A raw literal whose closing ' is missing before"
                            + " the end of its line."),
                    new DiagnosticCode("syntax.unknown-escape", "A backslash in a string that is not \\\", \\\\,"
                            + " \\$, \\n, \\r or \\t."),
                    new DiagnosticCode("syntax.unknown-unit", "A duration whose unit is not ms, s, m or h."),
                    new DiagnosticCode("syntax.number-too-large", "A whole number larger or smaller than a long"
                            + " holds."),
                    new DiagnosticCode("syntax.expected", "Something else stands where the grammar expects a"
                            + " word, a name, a value or a sign."),
                    new DiagnosticCode("syntax.placeholder", "A ${ in a string that does not hold one name, or one"
                            + " call, and its }."),
                    new DiagnosticCode("syntax.placeholder-in-name", "A name written as a string that holds a"
                            + " placeholder."),
                    new DiagnosticCode("syntax.invalid-name", "A name written as a string that is empty or holds a"
                            + " control character."),
                    new DiagnosticCode("syntax.unclosed-block", "A block whose closing } is missing."),
                    new DiagnosticCode("syntax.out-of-order", "A line of a later section of its block before a"
                            + " line of an earlier one."),
                    new DiagnosticCode("syntax.missing", "A block without a line it must have, or without any"
                            + " word of the group it has one of at least."),
                    new DiagnosticCode("syntax.repeated", "A second line of a word that stands once in its"
                            + " block."),
                    new DiagnosticCode("syntax.excluded", "Two lines of a block that may not stand together."),
                    new DiagnosticCode("syntax.not-yet-supported", "A word kept for a later version, where a"
                            + " statement is expected."),
                    new DiagnosticCode("syntax.second-specification", "A second specification in the file."),
                    new DiagnosticCode("syntax.after-end", "Text after the } that closes the specification."),
                    new DiagnosticCode("syntax.too-deep", "Items and each blocks nested in one another deeper than"
                            + " 64."),
                    new DiagnosticCode("syntax.too-many-mistakes", "The last diagnostic of a text with more than"
                            + " 100 mistakes: the rest are not reported."),
                    new DiagnosticCode(SpecCodes.MISSING_USES, "The first line of the specification is not its"
                            + " uses line."),
                    new DiagnosticCode(SpecCodes.DUPLICATE_FEATURE, "A feature named twice on the uses line."),
                    new DiagnosticCode(SpecCodes.CORE_NAMED, "The core named on the uses line; every text is the"
                            + " core."),
                    new DiagnosticCode(SpecCodes.NOT_IN_USES, "A word, a query language, a provider of"
                            + " functions, a provider of signers or a fetcher of a feature the uses line does not"
                            + " name."),
                    new DiagnosticCode(SpecCodes.UNKNOWN_FEATURE, "A feature the server does not have; the"
                            + " message names those it has."),
                    new DiagnosticCode(SpecCodes.UNKNOWN_VERSION, "A version of a feature the server does not"
                            + " read; the message names the version it has."),
                    new DiagnosticCode(SpecCodes.LATER_WORD, "A word of a later minor version of its feature than"
                            + " the uses line names."),
                    new DiagnosticCode("model.duplicate-parameter", "Two parameters of the specification, or of a"
                            + " function, with the same name."),
                    new DiagnosticCode("model.escaped-placeholder", "A string that holds an escaped ${."),
                    new DiagnosticCode("model.not-plain-text", "A placeholder where the text is plain text, or a"
                            + " ${ in a text argument of a call."),
                    new DiagnosticCode("model.blank-text", "An empty or blank string where a name or a text is"
                            + " needed, or the blank name of a setting or of a secret."),
                    new DiagnosticCode("variable.unset", "A value reads a name that is not seen where it"
                            + " stands."),
                    new DiagnosticCode("variable.unknown-parameter", "A task gives a value for a parameter the"
                            + " specification does not have."),
                    new DiagnosticCode("variable.parameter-type", "A task gives a parameter a value its type does"
                            + " not take.")));

    private CoreFeature() {
    }
}
