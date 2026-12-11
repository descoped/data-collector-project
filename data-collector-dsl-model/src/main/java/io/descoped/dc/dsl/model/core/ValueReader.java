package io.descoped.dc.dsl.model.core;

import io.descoped.dc.api.model.FunctionArgument;
import io.descoped.dc.api.model.FunctionCall;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.Secret;
import io.descoped.dc.api.model.Setting;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.dsl.model.ModelCodes;
import io.descoped.dc.dsl.syntax.BooleanLiteral;
import io.descoped.dc.dsl.syntax.CallArgument;
import io.descoped.dc.dsl.syntax.CallValue;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Placeholder;
import io.descoped.dc.dsl.syntax.RawLiteral;
import io.descoped.dc.dsl.syntax.SecretValue;
import io.descoped.dc.dsl.syntax.SettingValue;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.StringPart;
import io.descoped.dc.dsl.syntax.TextPart;

import java.util.ArrayList;
import java.util.List;

/**
 * Values: a string is a {@link Template}, its parts joined, the text as cooked and each placeholder as written
 * (<code>${name}</code> or <code>${provider.function(...)}</code>); a whole number and <code>true</code> or
 * <code>false</code> are a {@link Literal} of a {@code Long} or a {@code Boolean}; <code>setting 'name'</code> is a
 * {@link Setting}; <code>secret 'name'</code> is a {@link Secret}; <code>provider.function(...)</code> is a {@link FunctionCall}, each argument a {@link Reference}
 * for a name, a {@link Literal}, a {@link Setting}, or a {@link Template} of plain text for a raw literal. A string
 * where the model holds plain text is its text, without a placeholder.
 */
public final class ValueReader {

    private static final String PLACEHOLDER_START = "${";
    // what a field the model needs a name in takes after a diagnostic, so that the reading goes on
    private static final String STAND_IN = "-";

    private ValueReader() {
    }

    public static Value value(Reading reading, io.descoped.dc.dsl.syntax.Value value) {
        return switch (value) {
            case StringLiteral string -> template(reading, string);
            case IntegerLiteral number -> new Literal(number.value());
            case BooleanLiteral bool -> new Literal(bool.value());
            case SettingValue setting -> setting(reading, setting);
            case SecretValue secret -> secret(reading, secret);
            case CallValue call -> call(reading, call);
        };
    }

    public static Template template(Reading reading, StringLiteral string) {
        StringBuilder text = new StringBuilder();
        for (StringPart part : string.parts()) {
            switch (part) {
                case TextPart textPart -> {
                    // the lexer gives the text between two placeholders as one part, so an escaped '${' is never
                    // split over two parts
                    if (textPart.text().contains(PLACEHOLDER_START)) {
                        reading.report(ModelCodes.ESCAPED_PLACEHOLDER, textPart.span(), "a string holds an escaped"
                                + " '${', which a template cannot hold yet");
                        text.append(textPart.text().replace(PLACEHOLDER_START, "$"));
                    } else {
                        text.append(textPart.text());
                    }
                }
                case Placeholder placeholder -> text.append(placeholder.written());
            }
        }
        return new Template(text.toString());
    }

    private static Setting setting(Reading reading, SettingValue setting) {
        if (setting.name().text().isBlank()) {
            reading.report(ModelCodes.BLANK_TEXT, setting.name().span(), "the name of a setting is empty or blank");
            return new Setting(STAND_IN);
        }
        return new Setting(setting.name().text());
    }

    private static Secret secret(Reading reading, SecretValue secret) {
        if (secret.name().text().isBlank()) {
            reading.report(ModelCodes.BLANK_TEXT, secret.name().span(), "the name of a secret is empty or blank");
            return new Secret(STAND_IN);
        }
        return new Secret(secret.name().text());
    }

    private static FunctionCall call(Reading reading, CallValue call) {
        List<FunctionArgument> arguments = new ArrayList<>(call.arguments().size());
        for (CallArgument argument : call.arguments()) {
            arguments.add(argument(reading, argument));
        }
        return new FunctionCall(call.provider().text(), call.function().text(), arguments);
    }

    /**
     * An argument of a call or of a signer: a name a {@link Reference}, a whole number or a boolean a
     * {@link Literal}, a setting a {@link Setting}, and a text in quotes a {@link Template} of plain text.
     */
    public static FunctionArgument argument(Reading reading, CallArgument argument) {
        return switch (argument) {
            case Name name -> new Reference(name.text());
            case IntegerLiteral number -> new Literal(number.value());
            case BooleanLiteral bool -> new Literal(bool.value());
            case SettingValue setting -> setting(reading, setting);
            case RawLiteral raw -> plainArgument(reading, raw);
        };
    }

    // a text in quotes as an argument is plain text: a '${' in it would be a placeholder, which it cannot hold
    private static Template plainArgument(Reading reading, RawLiteral raw) {
        if (raw.text().contains(PLACEHOLDER_START)) {
            reading.report(ModelCodes.NOT_PLAIN_TEXT, raw.span(), "a text argument of a call or a signer is plain"
                    + " text and cannot hold a '${'");
            return new Template(raw.text().replace(PLACEHOLDER_START, "$"));
        }
        return new Template(raw.text());
    }

    /**
     * The text of a string where the model holds plain text, which may be empty.
     *
     * @param what what the string is, for the message ("the topic")
     */
    public static String plain(Reading reading, StringLiteral string, String what) {
        StringBuilder text = new StringBuilder();
        boolean reported = false;
        for (StringPart part : string.parts()) {
            switch (part) {
                case TextPart textPart -> text.append(textPart.text());
                // only the first placeholder is reported
                case Placeholder placeholder -> reported = reported || notPlain(reading, placeholder, what);
            }
        }
        return text.toString();
    }

    // reports a placeholder where the text is plain; true
    private static boolean notPlain(Reading reading, Placeholder placeholder, String what) {
        reading.report(ModelCodes.NOT_PLAIN_TEXT, placeholder.span(), what + " is plain text and cannot hold a ${...}");
        return true;
    }

    /**
     * The text of a string where the model needs a name: plain text that is not blank.
     *
     * @param what what the string is, for the message ("the topic")
     */
    public static String name(Reading reading, StringLiteral string, String what) {
        String text = plain(reading, string, what);
        if (text.isBlank()) {
            if (string.parts().stream().noneMatch(Placeholder.class::isInstance)) {
                reading.report(ModelCodes.BLANK_TEXT, string.span(), what + " is empty or blank");
            }
            return STAND_IN;
        }
        return text;
    }
}
