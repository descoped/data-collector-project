package io.descoped.dc.server.plugins;

/**
 * A plug-in that cannot be installed, which stops the start. Its message names the plug-in's folder and says why in
 * names of modules, classes and providers. It never has a cause: what a plug-in throws may say a configuration value
 * or a secret, so only the class of it is named.
 */
public final class PluginException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    PluginException(String message) {
        super(message);
    }
}
