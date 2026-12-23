package io.descoped.dc.core.value;

import io.descoped.dc.api.function.ProvidedFunction;
import io.descoped.dc.api.function.ValueFunction;
import io.descoped.dc.api.model.FunctionArgument;
import io.descoped.dc.api.model.FunctionCall;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.Secret;
import io.descoped.dc.api.model.Setting;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.core.security.Masking;
import io.descoped.dc.core.util.ConfigurationMap;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * The rules of the values of a specification, each in one place: what a value gives, how it is written into a text,
 * what it reads, how a number is read from it, and how a whole number is added to it. Nothing in a value is
 * evaluated as code: a value is a text with names and calls in it, a whole number, a boolean, a setting or a call.
 * <ul>
 *   <li>A {@link Template} gives text: each <code>${name}</code> the text of the value of the name, each
 *       <code>${provider.function(...)}</code> the text of what the function gives, and the text around them as it
 *       is. A value is written as {@link ValueText} writes it, and nothing ({@code null}) is never written: it fails
 *       the step with an {@link EvaluationException} that names the field and the name, the setting or the function,
 *       never a value.</li>
 *   <li>A {@link Literal} gives its {@code Long} or {@code Boolean}.</li>
 *   <li>A {@link Setting} gives the value of the configuration key {@code data.collector.settings.<name>}, as text, or nothing when the
 *       key is not set ({@link #SETTING_PREFIX}): no other key of the configuration can be read.</li>
 *   <li>A {@link Secret} gives a {@link SecretText}, the secret by its name, and so does a text or a call that reads
 *       one through a name: the text of the secret is read from the worker's secrets provider ({@link SecretSource})
 *       only where a text of a request is filled in ({@link #fill}), which tells the name of each secret it reads, so
 *       that the request is checked against the origins the secret is bound to; it is read into guarded memory that
 *       is closed once the text is copied into the request. The text is put together in an array that is wiped
 *       ({@link WipedText}), and a body is made without a {@code String} of it ({@link #fillBytes}). A text that is
 *       written to the stream or names where a request goes ({@link #fillPublic}), and {@link ValueText}, refuse
 *       it.</li>
 *   <li>A {@link FunctionCall} gives what its function gives for the values of its arguments, in order: a name its
 *       value with its type, a whole number a {@code Long}, a boolean a {@code Boolean}, a text a {@code String} and a
 *       setting its text or {@code null}. A function that throws fails the step, with a message that names the
 *       function and the class of what was thrown, never its message or a value.</li>
 *   <li>A number is read from a value by {@link #number}: a number, or a text that reads as one.</li>
 *   <li>A whole number is added to a value by {@link #add}: nothing stays nothing, and a value that is not a whole
 *       number fails.</li>
 * </ul>
 * An instance holds what a run reads its values with: the settings of its configuration, its secrets and the functions
 * of the providers. It is immutable and shared by the threads of the run.
 */
public final class Values {

    /**
     * The prefix of the configuration keys a setting reads: {@code setting 'a.b'} reads {@code data.collector.settings.a.b}.
     */
    public static final String SETTING_PREFIX = "data.collector.settings.";

    // a whole or decimal number, as a text of a query writes it
    private static final Pattern NUMBER = Pattern.compile("-?\\d+(\\.\\d+)?");
    private static final String NO_NULL = ": a null cannot be written into a string";

    private final Map<String, String> settings;
    private final FunctionProviders functions;
    private final SecretSource secrets;

    private Values(Map<String, String> settings, FunctionProviders functions, SecretSource secrets) {
        this.settings = Map.copyOf(settings);
        this.functions = functions;
        this.secrets = secrets;
    }

    /**
     * The values of a run: the settings of a configuration, and the functions of the installed providers.
     *
     * @param configuration the configuration, or {@code null} for no settings
     * @return the values
     * @throws IllegalStateException if the function providers cannot be loaded ({@link FunctionProviders#installed()})
     */
    public static Values of(ConfigurationMap configuration) {
        return of(settings(configuration), FunctionProviders.installed());
    }

    /**
     * The values of the given settings and functions.
     *
     * @param settings  the settings, by their names without {@link #SETTING_PREFIX}
     * @param functions the functions
     * @return the values
     */
    public static Values of(Map<String, String> settings, FunctionProviders functions) {
        return new Values(settings, functions, SecretSource.NONE);
    }

    /**
     * These values with the secrets of a run: without them, a secret cannot be read.
     *
     * @param source where the secrets are read
     * @return the values
     */
    public Values withSecrets(SecretSource source) {
        return new Values(settings, functions, Objects.requireNonNull(source, "source"));
    }

    /**
     * The settings of a configuration: its keys under {@link #SETTING_PREFIX}, without the prefix.
     *
     * @param configuration the configuration, or {@code null}
     * @return the settings; empty for {@code null}
     */
    public static Map<String, String> settings(ConfigurationMap configuration) {
        if (configuration == null) {
            return Map.of();
        }
        Map<String, String> settings = new LinkedHashMap<>();
        configuration.asMap().forEach((key, value) -> {
            if (key.startsWith(SETTING_PREFIX) && key.length() > SETTING_PREFIX.length() && value != null) {
                settings.put(key.substring(SETTING_PREFIX.length()), value);
            }
        });
        return Collections.unmodifiableMap(settings);
    }

    /**
     * What a value gives, with its type: a template its text, filled in; a literal its number or boolean; a setting
     * its text or {@code null}; a call what its function gives; and a value that reads a secret, directly or through
     * a name that holds one, a {@link SecretText} that keeps it unfilled, never its text.
     *
     * @param value the value, or {@code null}
     * @param names the names the value sees
     * @param field what the value is, named in a failure: the field of the step, such as {@code url}
     * @return the value, or {@code null}
     * @throws EvaluationException when a template cannot be filled in or a function fails
     */
    public Object value(Value value, Map<String, ?> names, String field) {
        Set<String> read = secrets(value, names);
        if (!read.isEmpty()) {
            return new SecretText(value, names, read);
        }
        return switch (value) {
            case null -> null;
            case Template template -> fill(template, names, field, Values::neverASecret);
            case Literal literal -> literal.value();
            case Setting setting -> settings.get(setting.name());
            case Secret secret -> throw new IllegalStateException("the secret '" + secret.name() + "' is read");
            case FunctionCall call -> call(call, names, field, Values::neverASecret);
        };
    }

    /**
     * A value as text that is written to the stream, a page mark, a query or a log, or that names where a request
     * goes (a topic, a content key, a state value, the source's URL, an issuer): as {@link #fill} gives it, but a value
     * that reads a secret, directly, through a name that holds one or through an argument of a call, is refused before
     * anything of it is read or called.
     *
     * @param value the value, or {@code null}
     * @param names the names the value sees
     * @param field what the value is, named in a failure
     * @return the text; {@code null} for {@code null}
     * @throws EvaluationException when the value reads a secret, or as {@link #fill}
     */
    public String fillPublic(Value value, Map<String, ?> names, String field) {
        if (!secrets(value, names).isEmpty()) {
            throw new EvaluationException("The " + field + " reads a secret, which goes only into the URL, a header"
                    + " or the body of a request: never to the stream, a page mark, a query or a log");
        }
        return fill(value, names, field, Values::neverASecret);
    }

    /**
     * A value as text, as a field of a request has it: a template filled in, any other value written as
     * {@link ValueText} writes it. Each secret it reads, directly, through a name that holds one or through an
     * argument of a call, is told to {@code read} by its name before it is read, so that the request it goes into is
     * checked against the origins the secret is bound to.
     *
     * @param value the value, or {@code null}
     * @param names the names the value sees
     * @param field what the value is, named in a failure
     * @param read  told the name of each secret the value reads, before it is read; it may throw to refuse it
     * @return the text; {@code null} for {@code null}
     * @throws EvaluationException when the value, or a name or a call in it, gives nothing, or a function fails
     */
    public String fill(Value value, Map<String, ?> names, String field, Consumer<String> read) {
        return switch (value) {
            case null -> null;
            case Template template -> fill(template, names, field, read);
            case Literal literal -> literal.text();
            case Setting setting -> text(settings.get(setting.name()), "The setting '" + setting.name() + "' in "
                    + field + " is not set");
            case Secret secret -> {
                read.accept(secret.name());
                yield secrets.text(secret.name());
            }
            case FunctionCall call -> text(call(call, names, field, read), "The call " + called(call) + " in " + field
                    + " returns nothing");
        };
    }

    /**
     * A value as {@link #fill} gives it, and as the stream keeps it: the same text with what reads a secret (a
     * {@code secret '...'}, a name that holds one, a call that reads one) written as {@link Masking#MASK}. A setting and
     * a call that reads no secret are kept, since the stream keeps what a source was asked; a log masks them on top.
     *
     * @param value the value, or {@code null}
     * @param names the names the value sees
     * @param field what the value is, named in a failure
     * @param read  told the name of each secret the value reads, before it is read; it may throw to refuse it
     * @return the text and the text the stream keeps; both {@code null} for {@code null}
     * @throws EvaluationException as {@link #fill}
     */
    public Filled fillStored(Value value, Map<String, ?> names, String field, Consumer<String> read) {
        if (value instanceof Template template && template.hasPlaceholders()
                && !(template.parts().size() == 1 && template.parts().getFirst() instanceof Template.Name(var name)
                && names.get(name) instanceof String)) {
            StringBuilder stored = new StringBuilder();
            try (WipedText text = new WipedText()) {
                fill(template, names, field, read, text, stored);
                return new Filled(text.text(), stored.toString());
            }
        }
        boolean[] readsASecret = new boolean[1];
        String text = fill(value, names, field, secret -> {
            readsASecret[0] = true;
            read.accept(secret);
        });
        return new Filled(text, readsASecret[0] ? Masking.MASK : text);
    }

    /**
     * A value filled in, as it is sent and as the stream keeps it.
     *
     * @param text   the text, as it is sent
     * @param stored the text with what reads a secret written as {@link Masking#MASK}
     */
    public record Filled(String text, String stored) {

        /**
         * The text as the stream keeps it: the text as it is sent may hold a secret.
         *
         * @return the record, without the text as it is sent
         */
        @Override
        public String toString() {
            return "Filled[stored=" + stored + "]";
        }
    }

    /**
     * A value as the bytes of a body: what {@link #fill} gives, encoded, with no {@code String} of what a template or
     * a secret gives. The caller wipes the array when it is done with it. What a function of a provider gives is a
     * {@code String} before it is encoded.
     *
     * @param value   the value
     * @param names   the names the value sees
     * @param field   what the value is, named in a failure
     * @param read    told the name of each secret the value reads, before it is read; it may throw to refuse it
     * @param charset the charset of the bytes
     * @return the bytes, in an array of their own
     * @throws EvaluationException as {@link #fill}
     */
    public byte[] fillBytes(Value value, Map<String, ?> names, String field, Consumer<String> read,
                            Charset charset) {
        try (WipedText text = new WipedText()) {
            switch (value) {
                case Template template when template.hasPlaceholders() -> fill(template, names, field, read, text);
                case Secret secret -> {
                    read.accept(secret.name());
                    secrets.append(secret.name(), text);
                }
                default -> text.append(fill(value, names, field, read));
            }
            return text.bytes(charset);
        }
    }

    /**
     * The names of the secrets a value reads with the names it sees: a secret's own, and those a name that holds a
     * {@link SecretText} reads, in a template or as an argument of a call. Nothing is read or called.
     *
     * @param value the value, or {@code null}
     * @param names the names the value sees
     * @return the names of the secrets
     */
    public static Set<String> secrets(Value value, Map<String, ?> names) {
        Set<String> read = new LinkedHashSet<>();
        switch (value) {
            case Secret secret -> read.add(secret.name());
            case Template template -> template.parts().forEach(part -> {
                switch (part) {
                    case Template.Name name -> read.addAll(held(names.get(name.name())));
                    case Template.Call call -> read.addAll(secrets(call.call(), names));
                    case Template.Plain _ -> {
                        // plain text reads nothing
                    }
                }
            });
            case FunctionCall call -> call.arguments().forEach(argument -> {
                if (argument instanceof Reference reference) {
                    read.addAll(held(names.get(reference.name())));
                }
            });
            case null, default -> {
                // a literal and a setting read no secret
            }
        }
        return read;
    }

    // the secrets a value of a name reads
    private static Set<String> held(Object value) {
        return value instanceof SecretText text ? text.secrets() : Set.of();
    }

    // where no secret can be read: a value that reads none
    private static void neverASecret(String name) {
        throw new IllegalStateException("the secret '" + name + "' is read where none is");
    }

    /**
     * A value as text for a dry run's answer: as {@link #fill} gives it, but a name that is secret, a setting and a
     * call written as {@link Masking#MASK}, so that no secret and no value of the configuration is shown.
     *
     * @param value  the value, or {@code null}
     * @param names  the names the value sees
     * @param secret whether a name is secret
     * @param field  the field the value is in, which a failure names
     * @return the text; {@code null} for {@code null}
     * @throws EvaluationException when a name that is not secret holds nothing
     */
    public static String masked(Value value, Map<String, ?> names, Predicate<String> secret, String field) {
        return switch (value) {
            case null -> null;
            case Template template -> {
                StringBuilder text = new StringBuilder();
                for (Template.Part part : template.parts()) {
                    switch (part) {
                        case Template.Plain plain -> text.append(plain.text());
                        case Template.Name name -> text.append(secret.test(name.name()) ? Masking.MASK
                                : text(name(names, name.name(), field), "The name " + name.name() + " in " + field
                                + " is null"));
                        case Template.Call _ -> text.append(Masking.MASK);
                    }
                }
                yield text.toString();
            }
            case Literal literal -> literal.text();
            case Setting _, Secret _, FunctionCall _ -> Masking.MASK;
        };
    }

    private String fill(Template template, Map<String, ?> names, String field, Consumer<String> read) {
        if (!template.hasPlaceholders()) {
            return template.text();
        }
        // a template that is one name that holds a text gives that text itself: no copy of it is made
        if (template.parts().size() == 1 && template.parts().getFirst() instanceof Template.Name(var name)
                && names.get(name) instanceof String only) {
            return only;
        }
        try (WipedText text = new WipedText()) {
            fill(template, names, field, read, text);
            return text.text();
        }
    }

    // the parts of a template, appended to a text that is wiped once what is made of it is made
    private void fill(Template template, Map<String, ?> names, String field, Consumer<String> read, WipedText text) {
        fill(template, names, field, read, text, null);
    }

    // the same, and when stored is given, the text as the stream keeps it appended to it: what reads a secret, a name
    // that holds one or a call that reads one, is written as Masking.MASK there
    private void fill(Template template, Map<String, ?> names, String field, Consumer<String> read, WipedText text,
                      StringBuilder stored) {
        for (Template.Part part : template.parts()) {
            switch (part) {
                case Template.Plain plain -> {
                    text.append(plain.text());
                    if (stored != null) {
                        stored.append(plain.text());
                    }
                }
                case Template.Name name -> {
                    Object named = name(names, name.name(), field);
                    if (named instanceof SecretText(Secret(var secret), _, _)) {
                        read.accept(secret);
                        secrets.append(secret, text);
                    } else if (named instanceof SecretText held && held.value() instanceof Template inner) {
                        fill(inner, held.names(), field, read, text);
                    } else if (named instanceof SecretText held) {
                        text.append(text(reveal(held, field, read), "The name " + name.name() + " in " + field
                                + " is null"));
                    } else {
                        String given = text(named, "The name " + name.name() + " in " + field + " is null");
                        text.append(given);
                        if (stored != null) {
                            stored.append(given);
                        }
                        continue;
                    }
                    if (stored != null) {
                        stored.append(Masking.MASK);
                    }
                }
                case Template.Call call -> {
                    boolean[] readsASecret = new boolean[1];
                    String given = text(call(call.call(), names, field, secret -> {
                        readsASecret[0] = true;
                        read.accept(secret);
                    }), "The call " + called(call.call()) + " in " + field + " returns nothing");
                    text.append(given);
                    if (stored != null) {
                        stored.append(readsASecret[0] ? Masking.MASK : given);
                    }
                }
            }
        }
    }

    // what a value that reads a secret gives, filled in now with the names it saw: a secret its text, a template its
    // text, a call what its function gives
    private Object reveal(SecretText held, String field, Consumer<String> read) {
        return switch (held.value()) {
            case Secret(var secret) -> {
                read.accept(secret);
                yield secrets.text(secret);
            }
            case Template template -> fill(template, held.names(), field, read);
            case FunctionCall call -> call(call, held.names(), field, read);
            case Literal _, Setting _ -> throw new IllegalStateException("a literal and a setting read no secret");
        };
    }

    // the value of a name; a name the step does not see fails, which only a run after a process step can meet
    private static Object name(Map<String, ?> names, String name, String field) {
        if (!names.containsKey(name)) {
            throw new EvaluationException("The name " + name + " in " + field + " is not set");
        }
        return names.get(name);
    }

    private static String text(Object value, String nothing) {
        if (value == null) {
            throw new EvaluationException(nothing + NO_NULL);
        }
        return ValueText.of(value);
    }

    // what a function gives for the values of the call's arguments
    private Object call(FunctionCall call, Map<String, ?> names, String field, Consumer<String> read) {
        ProvidedFunction provided = functions.find(call.provider(), call.function());
        ValueFunction function = provided == null ? null : provided.code();
        if (function == null) {
            throw new EvaluationException("The call " + called(call) + " in " + field + " names a function no"
                    + " installed provider has");
        }
        List<Object> arguments = new ArrayList<>(call.arguments().size());
        for (FunctionArgument argument : call.arguments()) {
            arguments.add(argument(argument, names, field, read));
        }
        try {
            return function.apply(Collections.unmodifiableList(arguments));
        } catch (RuntimeException e) {
            // the function's message is not shown, nor kept as the cause: it may hold an argument
            throw new EvaluationException("The call " + called(call) + " in " + field + " failed with "
                    + e.getClass().getName());
        }
    }

    /**
     * The value of an argument of a call or of a signer, with its type: a name the value it holds, a whole number a
     * {@code Long}, a boolean a {@code Boolean}, plain text a {@code String}, and a setting its text or {@code null}. A
     * name that holds a secret, or what is made of one ({@link SecretText}), gives it filled in now, each secret it reads
     * told to {@code read} first: what the function or the signer makes of it is secret.
     *
     * @param argument the argument
     * @param names    the names the argument sees
     * @param field    what holds the argument, named in a failure
     * @param read     told the name of each secret the argument reads, before it is read; it may throw to refuse it
     * @return the value, or {@code null}
     * @throws EvaluationException when a name the argument reads is not set
     */
    public Object argument(FunctionArgument argument, Map<String, ?> names, String field, Consumer<String> read) {
        return switch (argument) {
            case Reference reference -> {
                Object named = name(names, reference.name(), field);
                yield named instanceof SecretText held ? reveal(held, field, read) : named;
            }
            case Literal literal -> literal.value();
            case Setting setting -> settings.get(setting.name());
            case Template text -> text.text();
        };
    }

    private static String called(FunctionCall call) {
        return call.provider() + "." + call.function();
    }

    /**
     * The names a value reads: each <code>${name}</code> of a template, and each name that is an argument of a call,
     * in the order written.
     *
     * @param value the value, or {@code null}
     * @return the names
     */
    public static Set<String> names(Value value) {
        Set<String> names = new LinkedHashSet<>();
        switch (value) {
            case Template template -> template.parts().forEach(part -> {
                switch (part) {
                    case Template.Name name -> names.add(name.name());
                    case Template.Call call -> names.addAll(names(call.call()));
                    case Template.Plain _ -> {
                        // plain text reads nothing
                    }
                }
            });
            case FunctionCall call -> call.arguments().forEach(argument -> {
                if (argument instanceof Reference reference) {
                    names.add(reference.name());
                }
            });
            case null, default -> {
                // a literal and a setting read no name
            }
        }
        return names;
    }

    /**
     * The calls of functions a value makes: the value itself, or the calls in a template, in the order written.
     *
     * @param value the value, or {@code null}
     * @return the calls
     */
    public static List<FunctionCall> calls(Value value) {
        return switch (value) {
            case FunctionCall call -> List.of(call);
            case Template template -> template.parts().stream()
                    .filter(Template.Call.class::isInstance)
                    .map(part -> ((Template.Call) part).call())
                    .toList();
            case null, default -> List.of();
        };
    }

    /**
     * Whether a value is a secret ({@code secret 'name'}).
     *
     * @param value the value, or {@code null}
     * @return {@code true} when it is one
     */
    public static boolean readsSecret(Value value) {
        return value instanceof Secret;
    }

    /**
     * Whether a value reads a setting: it is one, or a call it makes has one as an argument.
     *
     * @param value the value, or {@code null}
     * @return {@code true} when it does
     */
    public static boolean readsSetting(Value value) {
        return value instanceof Setting || calls(value).stream()
                .anyMatch(call -> call.arguments().stream().anyMatch(Setting.class::isInstance));
    }

    /**
     * A value as a number: a number of any type, or a text that reads as one: an optional minus, digits, and an
     * optional decimal part after a point ({@code "10"}, {@code "-2.5"}), with spaces around it left out. XPath,
     * regex and CSS give text, and their {@code "10"} is the number 10.
     *
     * @param value the value
     * @return the number, or {@code null} when the value is not one
     */
    public static BigDecimal number(Object value) {
        return switch (value) {
            case BigDecimal decimal -> decimal;
            case Double number when number.isNaN() || number.isInfinite() -> null;
            case Float number when number.isNaN() || number.isInfinite() -> null;
            case Number number -> new BigDecimal(number.toString());
            case CharSequence text -> {
                String trimmed = text.toString().strip();
                yield NUMBER.matcher(trimmed).matches() ? new BigDecimal(trimmed) : null;
            }
            case null, default -> null;
        };
    }

    /**
     * A whole number added to a value, as a {@code next} with {@code + n} or {@code - n} does: nothing stays nothing,
     * which ends a feed; a whole number ({@link #number} that has no fraction, so also a text that reads as one) is
     * that number plus the whole number, a {@code Long}. With nothing to add the value is given as it is.
     *
     * @param value the value
     * @param add   the whole number to add; {@code 0} for none
     * @return the sum, or the value
     * @throws IllegalArgumentException when the value is not a whole number, or the sum is not a {@code long}; the
     *                                  message never shows the value
     */
    public static Object add(Object value, long add) {
        if (add == 0 || value == null) {
            return value;
        }
        BigDecimal number = number(value);
        if (number == null || number.stripTrailingZeros().scale() > 0) {
            throw new IllegalArgumentException("a whole number is added to a value that is not a whole number");
        }
        try {
            return Math.addExact(number.longValueExact(), add);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("the sum is larger than a whole number can represent", e);
        }
    }
}
