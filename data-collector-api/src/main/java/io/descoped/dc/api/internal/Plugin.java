package io.descoped.dc.api.internal;

import java.util.List;

/**
 * A plug-in that was loaded.
 *
 * @param name  its name: the name of its folder
 * @param layer its module layer
 * @param gives what it gives dc, each as its kind and its name
 */
public record Plugin(String name, ModuleLayer layer, List<String> gives) {

    /**
     * A plug-in that was loaded.
     *
     * @param name  its name: the name of its folder
     * @param layer its module layer
     * @param gives what it gives dc, each as its kind and its name
     */
    public Plugin {
        gives = List.copyOf(gives);
    }
}
