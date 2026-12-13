package io.descoped.dc.core.engine;

import io.descoped.dc.api.error.RunFailedException;

/**
 * The failure of a plug-in's code (a fetcher, a browser session, a connector's walk) as the run knows it: what dc may
 * tell of it, and nothing else. The plug-in's own exception is not kept, as a cause or as a suppressed one: the message
 * of another library's exception may hold a URL's path or query, a part of a document or a value of the configuration,
 * and a cause reaches the log of the server and {@code GET /health} whole. The message names the class of the failure
 * and of each cause, and the reason of a failure that gives one ({@code FetchFailedException}, {@code
 * WalkFailedException}), which its author wrote to be told.
 */
public final class PlugInFailure extends RunFailedException {

    @java.io.Serial
    private static final long serialVersionUID = 1L;

    private PlugInFailure(String message) {
        super(message);
    }

    /**
     * The failure of a plug-in's code.
     *
     * @param what what failed, such as {@code The fetcher browser}
     * @param told what dc may tell of the failure, as {@link RequestSender#failure(Throwable)} gives it
     * @return the failure, which has no cause
     */
    public static PlugInFailure of(String what, String told) {
        return new PlugInFailure(what + " failed with " + told);
    }

    /**
     * Whether an exception is one of dc's own, which wrote its message: a class of the API or of core. Another is
     * the plug-in's, or a library's, whatever it says, also a plug-in of dc's own, whose package is not the
     * engine's.
     *
     * @param failure the exception
     * @return {@code true} when dc's
     */
    public static boolean dcs(Throwable failure) {
        String name = failure.getClass().getName();
        return name.startsWith("io.descoped.dc.core.") || name.startsWith("io.descoped.dc.api.");
    }
}
