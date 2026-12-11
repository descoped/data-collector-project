package io.descoped.dc.api.grammar;

import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.core.ModelCollections;

import java.time.Duration;
import java.util.Objects;

/**
 * What a text wrote in one slot of a connector's word, by the slot's kind ({@link SlotKind}).
 */
public sealed interface Field {

    /**
     * A name, of a slot of the kind {@link SlotKind#NAME} or {@link SlotKind#DATA_NAME}.
     *
     * @param name the name, not blank
     */
    record Name(String name) implements Field {

        /**
         * Creates the field.
         *
         * @param name the name
         * @throws NullPointerException     if it is {@code null}
         * @throws IllegalArgumentException if it is blank
         */
        public Name {
            ModelCollections.name(name, "name");
        }
    }

    /**
     * A value, of a slot of the kind {@link SlotKind#STRING} (a template) or {@link SlotKind#VALUE}: as the text
     * wrote it, unfilled. dc fills it when the connector runs.
     *
     * @param value the value
     */
    record Text(Value value) implements Field {

        /**
         * Creates the field.
         *
         * @param value the value
         * @throws NullPointerException if it is {@code null}
         */
        public Text {
            Objects.requireNonNull(value, "value");
        }
    }

    /**
     * A whole number, 0 or more, of a slot of the kind {@link SlotKind#NUMBER}.
     *
     * @param number the number
     */
    record Number(long number) implements Field {

        /**
         * Creates the field.
         *
         * @param number the number
         * @throws IllegalArgumentException if it is below 0
         */
        public Number {
            if (number < 0) {
                throw new IllegalArgumentException("number is below 0");
            }
        }
    }

    /**
     * The name of a login the specification declares, of a slot of the kind {@link SlotKind#LOGIN}: a walk sends an
     * ask with that login by this name ({@code Ask.withLogin}). New since the first version of the plug-in API.
     *
     * @param login the name of the login, not blank
     */
    record Login(String login) implements Field {

        /**
         * Creates the field.
         *
         * @param login the name of the login
         * @throws NullPointerException     if it is {@code null}
         * @throws IllegalArgumentException if it is blank
         */
        public Login {
            ModelCollections.name(login, "login");
        }
    }

    /**
     * A duration, of a slot of the kind {@link SlotKind#DURATION}.
     *
     * @param duration the duration, 0 or more
     */
    record Time(Duration duration) implements Field {

        /**
         * Creates the field.
         *
         * @param duration the duration
         * @throws NullPointerException     if it is {@code null}
         * @throws IllegalArgumentException if it is negative
         */
        public Time {
            Objects.requireNonNull(duration, "duration");
            if (duration.isNegative()) {
                throw new IllegalArgumentException("duration is negative");
            }
        }
    }
}
