package io.descoped.dc.api.draft;

import java.util.List;
import java.util.Objects;

/**
 * What a reader read of an API document for a draft: the format, the service, its variables, the resources a person
 * chose and the logins the document declares. Every text is a name, an enum value or a number of at most
 * {@value #MOST_WORD} characters, a path or a URL of at most 1,000, or a sentence of the reader's own of at most 300,
 * none of them blank or with a character that does not show (a control character, a line or paragraph separator, a
 * format character such as a direction mark). No text of the document but names, enum values and numbers is in it.
 *
 * @param title       what the document describes, by a name it gives: the namespace of a schema, the title of an
 *                    API
 * @param format      the format and its version: {@code OData 4.0}, {@code OpenAPI 3.1.0}
 * @param serviceRoot the root of the service, as the person named it or the document gives it, or {@code null}
 * @param variables   the variables of the service's URL
 * @param resources   the resources, in the order the person chose them
 * @param logins      the logins the document declares, each by its name
 * @param notes       the reader's own sentences about the whole document, each a line of a comment of the draft
 */
public record ApiOutline(String title, String format, String serviceRoot, List<ServerVariable> variables,
                         List<Resource> resources, List<LoginOption> logins, List<String> notes) {

    /** The most characters of a name, an enum value or a number. */
    public static final int MOST_WORD = 80;

    /**
     * Creates the outline; the lists are copied.
     *
     * @param title       what the document describes
     * @param format      the format and its version
     * @param serviceRoot the root of the service, or {@code null}
     * @param variables   the variables of the service's URL
     * @param resources   the resources
     * @param logins      the logins
     * @param notes       the reader's sentences
     * @throws NullPointerException     if a field but the root is {@code null}, or a list holds {@code null}
     * @throws IllegalArgumentException if a text is not as the outline requires, or two logins have one name
     */
    public ApiOutline {
        DraftTexts.word(title, "title");
        DraftTexts.word(format, "format");
        DraftTexts.optionalPath(serviceRoot, "serviceRoot");
        variables = DraftTexts.list(variables, "variables");
        resources = DraftTexts.list(resources, "resources");
        logins = DraftTexts.list(logins, "logins");
        notes = DraftTexts.sentences(notes, "notes");
        if (logins.stream().map(LoginOption::name).distinct().count() != logins.size()) {
            throw new IllegalArgumentException("two logins have one name");
        }
    }

    /**
     * A variable of the service's URL, such as the domain of a tenant.
     *
     * @param name         the name of the variable
     * @param defaultValue its default
     * @param values       the values it may take, when the document lists them; empty otherwise
     */
    public record ServerVariable(String name, String defaultValue, List<String> values) {

        /**
         * Creates the variable; the list is copied.
         *
         * @param name         the name
         * @param defaultValue the default
         * @param values       the values it may take
         * @throws NullPointerException     if a field is {@code null}
         * @throws IllegalArgumentException if a text is not a word of the outline
         */
        public ServerVariable {
            DraftTexts.word(name, "name");
            DraftTexts.word(defaultValue, "defaultValue");
            values = DraftTexts.words(values, "values");
        }
    }

    /**
     * An option of a resource's query that the draft does not set, with what the document says of it.
     *
     * @param name         the name of the option, such as {@code status} or {@code $orderby}
     * @param required     whether the document requires it
     * @param values       the values it may take, when the document lists them; empty otherwise
     * @param defaultValue its default, or {@code null}
     */
    public record QueryOption(String name, boolean required, List<String> values, String defaultValue) {

        /**
         * Creates the option; the list is copied.
         *
         * @param name         the name
         * @param required     whether it is required
         * @param values       the values it may take
         * @param defaultValue the default, or {@code null}
         * @throws NullPointerException     if the name or the values are {@code null}
         * @throws IllegalArgumentException if a text is not a word of the outline
         */
        public QueryOption {
            DraftTexts.word(name, "name");
            values = DraftTexts.words(values, "values");
            DraftTexts.optionalWord(defaultValue, "defaultValue");
        }
    }

    /**
     * The size of a page a resource may be asked for.
     *
     * @param parameter the query parameter that asks for it
     * @param most      the most items a page may hold, at least 1
     * @param found     how the reader knows it
     */
    public record PageSize(String parameter, long most, Found found) {

        /**
         * Creates the size.
         *
         * @param parameter the parameter
         * @param most      the most items
         * @param found     how it is known
         * @throws NullPointerException     if the parameter or the finding is {@code null}
         * @throws IllegalArgumentException if the parameter is not a word of the outline, or the most is below 1
         */
        public PageSize {
            DraftTexts.word(parameter, "parameter");
            if (most < 1) {
                throw new IllegalArgumentException("most is below 1");
            }
            Objects.requireNonNull(found, "found");
        }
    }
}
