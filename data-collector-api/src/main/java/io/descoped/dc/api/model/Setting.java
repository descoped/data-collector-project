package io.descoped.dc.api.model;

import io.descoped.dc.api.model.core.ModelCollections;
import io.descoped.dc.api.model.core.TemplateText;

/**
 * A value of the worker's configuration, written {@code setting 'name'}: the value of the configuration key
 * {@code data.collector.settings.<name>}, as text, or nothing when the key is not set. No other key of the configuration can be read.
 *
 * @param name the name of the setting, the configuration key without {@code data.collector.settings.}
 */
public record Setting(String name) implements Value, FunctionArgument {

    /**
     * Creates the setting.
     *
     * @param name the name
     * @throws NullPointerException     if the name is {@code null}
     * @throws IllegalArgumentException if the name is blank
     */
    public Setting {
        ModelCollections.name(name, "name");
    }

    /**
     * The setting as the text language writes it: {@code setting 'name'}, a quote in the name written twice.
     *
     * @return the text
     */
    @Override
    public String text() {
        return "setting " + TemplateText.quote(name);
    }
}
