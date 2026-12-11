package io.descoped.dc.api.internal;

/**
 * A plug-in that cannot be loaded, which stops the start of a server. Its message names the plug-in and says why in
 * names of modules, classes and providers. It never has a cause: what a plug-in throws may say a configuration value
 * or a secret, so only the class of it is named.
 */
public final class PluginException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * A plug-in refused.
     *
     * @param message why, in names of modules, classes and providers
     */
    public PluginException(String message) {
        super(message);
    }
}
