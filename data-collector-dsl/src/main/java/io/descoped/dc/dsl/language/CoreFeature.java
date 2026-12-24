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
            "What every specification shares, regardless of what it collects: the characters and tokens, the file,"
                    + " statement and block syntax, values, parameters, the topic and the uses line. It has no HTTP,"
                    + " no feed and no query language.",
            List.of(), null,
            List.of(
                    new Block(FILE, "the file", "A file: one specification, and the comments and blank lines"
                            + " around it.", List.of("the specification"), null, List.of()),
                    new Block(SPECIFICATION, "the specification", "A specification: its uses line first, then its"
                            + " headers, then its functions, at least one. The features define the keywords of its"
                            + " headers and functions.", List.of("the uses line", "the headers",
                            "the functions"), FUNCTION_GROUP, List.of())),
            List.of(
                    new SlotKind("name", "A name: an ASCII letter or _, then ASCII letters, digits, _ and -."),
                    new SlotKind("data-name", "A header, claim, part or entry name, which another system reads: a"
                            + " name, or a non-empty plain string without control characters."),
                    new SlotKind("string", "A string \"...\", which can contain ${name} and"
                            + " ${provider.function(...)}; the escapes are \\\", \\\\, \\$, \\n, \\r and \\t."),
                    new SlotKind("raw", "A raw literal '...': a query, a setting or secret name, or a string"
                            + " argument of a call. It has no escapes, and a ' in it is written ''."),
                    new SlotKind("number", "A whole number in the range of a long; a leading - makes it negative."),
                    new SlotKind("duration", "A whole number and a unit, ms, s, m or h, without a space: 15s."),
                    new SlotKind("value", "A string, a whole number, true, false, setting '...', secret '...', or a"
                            + " provider function call, provider.function(argument, ...)."),
                    new SlotKind("call-argument", "A call argument: a name, a raw literal, a whole number, true,"
                            + " false or setting '...'; never another call."),
                    new SlotKind("function", "The name of a provider's function."),
                    new SlotKind("version", "A version: a major number, followed by . and a minor number when the"
                            + " minor is not 0, such as 1 or 1.2.")),
            List.of(
                    word(SPECIFICATION, FILE, SPECIFICATION, 0).required().once()
                            .follows(slot("name", "the specification id"),
                                    slot("string", "its human-readable name; a plain string"), opens(SPECIFICATION))
                            .means("The specification: its id, its name, and its lines in a block. A file contains"
                                    + " one.")
                            .codes("syntax.second-specification", "syntax.after-end").build(),
                    word(USES, SPECIFICATION, USES, 0).required().once()
                            .follows(repeat(slot("name", "a feature"), slot("version", "the feature version the"
                                    + " specification is written for")))
                            .means("The features the specification uses, each with its version; the first line of"
                                    + " the specification. The core is never named: every specification uses the"
                                    + " core.")
                            .codes(SpecCodes.MISSING_USES, SpecCodes.DUPLICATE_FEATURE, SpecCodes.CORE_NAMED,
                                    SpecCodes.UNKNOWN_FEATURE, SpecCodes.UNKNOWN_VERSION, SpecCodes.LATER_WORD)
                            .build(),
                    word("topic", SPECIFICATION, HEADER, 1).required().once()
                            .follows(slot("string", "the topic, with parameter placeholders"))
                            .means("The topic the run publishes to.")
                            .codes("model.blank-text").build(),
                    word("parameter", SPECIFICATION, HEADER, 1)
                            .follows(slot("name", "the parameter name"), sign("="),
                                    slot("value", "its default"))
                            .means("A value a task may set, with its default; every function can read it.")
                            .codes("model.duplicate-parameter", "variable.unknown-parameter",
                                    "variable.parameter-type").build(),
                    word("setting", VALUE, VALUE, 0)
                            .follows(slot("raw", "the setting name; the worker reads the key"
                                    + " data.collector.settings.<name>"))
                            .means("The value of a setting in the worker's configuration, as a string, or no value"
                                    + " when it is not set; for values that are not secret.").build(),
                    word("secret", VALUE, VALUE, 0)
                            .follows(slot("raw", "the secret name in the worker's secrets provider"))
                            .means("A secret from the worker's secrets provider, as a string: read into guarded"
                                    + " memory where it is substituted, and secret wherever it is used. A value,"
                                    + " never a call argument.")
                            .codes("model.blank-text").build(),
                    word("true", VALUE, VALUE, 0).means("The boolean true.").build(),
                    word("false", VALUE, VALUE, 0).means("The boolean false.").build()),
            List.of(),
            List.of("delay", "backoff", "if", "else", "poll", "fragment", "use"),
            List.of(),
            List.of(), List.of(), List.of(
                    new DiagnosticCode("syntax.unexpected-character", "A character that starts no token, such as"
                            + " #, or a $ outside a string."),
                    new DiagnosticCode("syntax.unclosed-string", "A string without its closing \" before the end of"
                            + " its line."),
                    new DiagnosticCode("syntax.unclosed-literal", "A raw literal without its closing ' before the"
                            + " end of its line."),
                    new DiagnosticCode("syntax.unknown-escape", "A backslash in a string that is not \\\", \\\\,"
                            + " \\$, \\n, \\r or \\t."),
                    new DiagnosticCode("syntax.unknown-unit", "A duration whose unit is not ms, s, m or h."),
                    new DiagnosticCode("syntax.number-too-large", "A whole number outside the range of a long."),
                    new DiagnosticCode("syntax.expected", "The parser found something else where the grammar"
                            + " expects a keyword, a name, a value or a sign."),
                    new DiagnosticCode("syntax.placeholder", "A ${ in a string that is not followed by one name,"
                            + " or one call, and a }."),
                    new DiagnosticCode("syntax.placeholder-in-name", "A name written as a string that contains a"
                            + " placeholder."),
                    new DiagnosticCode("syntax.invalid-name", "A name written as a string that is empty or"
                            + " contains a control character."),
                    new DiagnosticCode("syntax.unclosed-block", "A block without its closing }."),
                    new DiagnosticCode("syntax.out-of-order", "A line of a later section of a block before a line"
                            + " of an earlier section."),
                    new DiagnosticCode("syntax.missing", "A block without a required line, or without any keyword"
                            + " of the group it requires at least one of."),
                    new DiagnosticCode("syntax.repeated", "A second line of a keyword that is allowed once in its"
                            + " block."),
                    new DiagnosticCode("syntax.excluded", "Two lines of a block that exclude each other."),
                    new DiagnosticCode("syntax.not-yet-supported", "A word reserved for a later version, where a"
                            + " statement is expected."),
                    new DiagnosticCode("syntax.second-specification", "A second specification in the file."),
                    new DiagnosticCode("syntax.after-end", "Content after the } that closes the specification."),
                    new DiagnosticCode("syntax.too-deep", "Items and each blocks nested more than 64 deep."),
                    new DiagnosticCode("syntax.too-many-mistakes", "The last diagnostic of a file with more than"
                            + " 100 errors: the rest are not reported."),
                    new DiagnosticCode(SpecCodes.MISSING_USES, "The first line of the specification is not its"
                            + " uses line."),
                    new DiagnosticCode(SpecCodes.DUPLICATE_FEATURE, "A feature named twice on the uses line."),
                    new DiagnosticCode(SpecCodes.CORE_NAMED, "The core named on the uses line; every specification"
                            + " uses the core."),
                    new DiagnosticCode(SpecCodes.NOT_IN_USES, "A keyword, query language, function provider,"
                            + " signer provider or fetcher of a feature that the uses line does not name."),
                    new DiagnosticCode(SpecCodes.UNKNOWN_FEATURE, "A feature the server does not have; the"
                            + " message lists the features it has."),
                    new DiagnosticCode(SpecCodes.UNKNOWN_VERSION, "A feature version the server does not support;"
                            + " the message names the version it has."),
                    new DiagnosticCode(SpecCodes.LATER_WORD, "A keyword of a later minor version of its feature"
                            + " than the uses line names."),
                    new DiagnosticCode("model.duplicate-parameter", "Two parameters with the same name in the"
                            + " specification or in a function."),
                    new DiagnosticCode("model.escaped-placeholder", "A string that contains an escaped ${."),
                    new DiagnosticCode("model.not-plain-text", "A placeholder where a plain string is required, or"
                            + " a ${ in a string argument of a call."),
                    new DiagnosticCode("model.blank-text", "An empty or blank string where a name or a string is"
                            + " required, or a blank setting or secret name."),
                    new DiagnosticCode("variable.unset", "A value reads a name that is not in scope at its"
                            + " location."),
                    new DiagnosticCode("variable.unknown-parameter", "A task sets a parameter that the"
                            + " specification does not declare."),
                    new DiagnosticCode("variable.parameter-type", "A task sets a parameter to a value its type"
                            + " does not accept.")));

    private CoreFeature() {
    }
}
