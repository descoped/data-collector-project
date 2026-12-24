package io.descoped.dc.dsl.model.core;

import io.descoped.dc.api.model.FunctionArgument;
import io.descoped.dc.api.model.FunctionCall;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.Secret;
import io.descoped.dc.api.model.Setting;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Fetch;
import io.descoped.dc.api.model.api.Signer;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.api.ApiFeature;
import io.descoped.dc.dsl.api.FetchOption;
import io.descoped.dc.dsl.api.FetchWith;
import io.descoped.dc.dsl.api.Offset;
import io.descoped.dc.dsl.api.SignedBy;
import io.descoped.dc.dsl.api.SignerArgument;
import io.descoped.dc.dsl.model.PrintCodes;
import io.descoped.dc.dsl.syntax.BooleanLiteral;
import io.descoped.dc.dsl.syntax.CallArgument;
import io.descoped.dc.dsl.syntax.CallValue;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Placeholder;
import io.descoped.dc.dsl.syntax.RawLiteral;
import io.descoped.dc.dsl.syntax.SecretValue;
import io.descoped.dc.dsl.syntax.SettingValue;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.StringPart;
import io.descoped.dc.dsl.syntax.Tokens;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Values, the mirror of {@link ValueReader}: a {@link Template} is a string, its text escaped where the lexer needs
 * it and each of its placeholders as written; a {@link Literal} is its whole number, or <code>true</code> or
 * <code>false</code>; a {@link Setting} is <code>setting 'name'</code>; a {@link Secret} is
 * <code>secret 'name'</code>; a {@link FunctionCall} is
 * <code>provider.function(...)</code>; plain text is a string with each <code>${</code> escaped, so that it holds no
 * placeholder. A string holds a line break as an escape, a raw literal cannot hold one. A message names the field,
 * never its text.
 */
public final class ValueWriter {

    private static final String LINE_BREAK = " contains a line break, which no raw literal of the language can contain";

    private ValueWriter() {
    }

    /**
     * A value of a field.
     *
     * @param what what the value is, for the message ("the URL of the function 'page'")
     */
    public static io.descoped.dc.dsl.syntax.Value value(Printing printing, Value value, StepAddress address, String field,
                                                 String what) {
        return switch (value) {
            case Template template -> template(printing, template, address, field, what);
            case Literal literal -> literal(literal);
            case Setting setting -> setting(printing, setting, address, field, what);
            case Secret(var name) -> new SecretValue(Printing.NO_SPAN, raw(printing, name, address, field, what));
            case FunctionCall call -> call(printing, call, address, field, what);
        };
    }

    // a whole number as an integer of the text, a boolean as true or false
    public static io.descoped.dc.dsl.syntax.Value literal(Literal literal) {
        return switch (literal.value()) {
            case Long number -> Printing.integer(number);
            case Boolean bool -> new BooleanLiteral(Printing.NO_SPAN, bool);
            default -> throw new IllegalStateException("A literal is a Long or a Boolean");
        };
    }

    public static StringLiteral template(Printing printing, Template template, StepAddress address, String field,
                                  String what) {
        Optional<StringLiteral> string = Tokens.template(template.text());
        if (string.isPresent()) {
            for (StringPart part : string.get().parts()) {
                if (part instanceof Placeholder placeholder && placeholder.call() != null) {
                    printing.uses(placeholder.call().provider().text(), () -> address, field);
                }
            }
            return string.get();
        }
        // a line break in the text of a template is an escape; one in a text argument of a call in it is not
        if (!lineBreak(printing, template.text(), address, field, what)) {
            printing.report(PrintCodes.NOT_WRITABLE, address, field, what + " cannot be written as a string");
        }
        return Printing.STAND_IN_STRING;
    }

    private static SettingValue setting(Printing printing, Setting setting, StepAddress address, String field,
                                        String what) {
        return new SettingValue(Printing.NO_SPAN, raw(printing, setting.name(), address, field, what));
    }

    private static CallValue call(Printing printing, FunctionCall call, StepAddress address, String field,
                                  String what) {
        Name provider = printing.name(call.provider(), address, field, "the provider of the call in " + what);
        printing.uses(call.provider(), () -> address, field);
        Name function = printing.name(call.function(), address, field, "the function of the call in " + what);
        List<CallArgument> arguments = new ArrayList<>(call.arguments().size());
        for (FunctionArgument argument : call.arguments()) {
            arguments.add(argument(printing, argument, address, field, what));
        }
        return new CallValue(Printing.NO_SPAN, provider, function, arguments);
    }

    // an argument of a call or of a signer
    private static CallArgument argument(Printing printing, FunctionArgument argument, StepAddress address,
                                         String field, String what) {
        return switch (argument) {
            case Reference reference -> argumentName(printing, reference, address, field, what);
            case Literal literal -> (CallArgument) literal(literal);
            case Setting setting -> setting(printing, setting, address, field, what);
            case Template(var text) -> raw(printing, text, address, field, what);
        };
    }

    /**
     * A signer, <code>signed by provider.signer(name = argument, ...)</code>: an argument that is a reference to its
     * own name is written as the name alone.
     *
     * @param address the address of the request, {@code null} for the source
     * @param field   the field of the signer: {@code signer}, or {@code source} for the source's
     * @param what    what holds the signer, for a message ("the source")
     */
    public static SignedBy signer(Printing printing, Signer signer, StepAddress address, String field, String what) {
        String of = "the signer of " + what;
        Name provider = printing.name(signer.provider(), address, field, "the provider of " + of);
        printing.uses(signer.provider(), () -> address, field);
        Name name = printing.name(signer.name(), address, field, of);
        List<SignerArgument> arguments = new ArrayList<>(signer.arguments().size());
        signer.arguments().forEach((argument, value) -> {
            Name written = printing.name(argument, address, field, "an argument of " + of);
            arguments.add(new SignerArgument(Printing.NO_SPAN, written, value instanceof Reference(var referenced)
                    && referenced.equals(argument) ? null : argument(printing, value, address, field, of)));
        });
        return new SignedBy(Printing.NO_SPAN, Printing.NO_TRIVIA, provider, name, arguments);
    }

    /**
     * A fetcher, <code>fetch with fetcher(name = value, ...)</code>: an option that is a reference to its own name is
     * written as the name alone.
     *
     * @param address the address of the request
     * @param what    the request, for a message ("the function 'page'")
     */
    public static FetchWith fetch(Printing printing, Fetch fetch, StepAddress address, String what) {
        String field = "fetch";
        String of = "the fetcher of " + what;
        Name fetcher = printing.name(fetch.fetcher(), address, field, of);
        if (!ApiFeature.HTTP.equals(fetch.fetcher())) {
            printing.uses(fetch.fetcher(), () -> address, field);
        }
        List<FetchOption> options = new ArrayList<>(fetch.options().size());
        fetch.options().forEach((option, value) -> {
            Name written = printing.name(option, address, field, "an option of " + of);
            options.add(new FetchOption(Printing.NO_SPAN, written, value instanceof Reference(var referenced)
                    && referenced.equals(option) ? null : argument(printing, value, address, field, of)));
        });
        return new FetchWith(Printing.NO_SPAN, Printing.NO_TRIVIA, fetcher, options);
    }

    // a name as an argument: not true or false, which the text reads as booleans
    private static Name argumentName(Printing printing, Reference reference, StepAddress address, String field,
                                     String what) {
        if (reference.name().equals("true") || reference.name().equals("false")) {
            printing.report(PrintCodes.NOT_A_NAME, address, field, "the name '" + reference.name() + "' of an"
                    + " argument of " + what + " is a boolean in a specification");
            return Printing.STAND_IN_NAME;
        }
        return printing.name(reference.name(), address, field, "an argument of the call in " + what);
    }

    private static RawLiteral raw(Printing printing, String text, StepAddress address, String field, String what) {
        Optional<RawLiteral> raw = Tokens.raw(text);
        if (raw.isPresent()) {
            return raw.get();
        }
        if (!lineBreak(printing, text, address, field, what)) {
            printing.report(PrintCodes.NOT_WRITABLE, address, field, what + " cannot be written as a raw literal");
        }
        return Printing.STAND_IN_RAW;
    }

    /**
     * The <code>+ n</code> or <code>- n</code> of a next, or {@code null} for none; a whole number the text cannot
     * write after <code>-</code>, the smallest {@code long}, is reported.
     *
     * @param at the address of the next
     */
    public static Offset offset(Printing printing, long add, StepAddress at) {
        if (add == 0) {
            return null;
        }
        if (add == Long.MIN_VALUE) {
            printing.report(PrintCodes.OUT_OF_RANGE, at, "add", "the whole number the next adds is smaller than the"
                    + " language allows after '-'");
            return null;
        }
        return new Offset(Printing.NO_SPAN, add < 0, Printing.integer(Math.abs(add)));
    }

    /**
     * Plain text, which the reader reads without a placeholder.
     *
     * @param what what the text is, for the message ("the topic")
     */
    public static StringLiteral plain(Printing printing, String text, StepAddress address, String field, String what) {
        return plain(printing, Tokens.string(text), address, field, what);
    }

    /**
     * The string {@link Tokens#string(String)} gave for plain text, or, when it gave none, a stand-in and a
     * diagnostic that the text cannot be written as a string. A string holds every text, so no text gives one today.
     */
    public static StringLiteral plain(Printing printing, Optional<StringLiteral> string, StepAddress address, String field,
                               String what) {
        if (string.isPresent()) {
            return string.get();
        }
        printing.report(PrintCodes.NOT_WRITABLE, address, field, what + " cannot be written as a string");
        return Printing.STAND_IN_STRING;
    }

    /** Whether the text holds a line break, which no raw literal holds; reports it. */
    public static boolean lineBreak(Printing printing, String text, StepAddress address, String field, String what) {
        if (text.indexOf('\n') < 0) {
            return false;
        }
        printing.report(PrintCodes.LINE_BREAK, address, field, what + LINE_BREAK);
        return true;
    }
}
