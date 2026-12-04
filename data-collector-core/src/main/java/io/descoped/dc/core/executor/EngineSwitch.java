package io.descoped.dc.core.executor;

/**
 * The development switch that picks the engine a worker built from a model runs on: the system property
 * {@code dc.engine}, {@code nodes} (today's engine, the default: the model is lowered to nodes) or {@code model} (the
 * engine that runs the model directly, {@code io.descoped.dc.core.engine}). It is read here only, when a worker is
 * built from a model; a worker built from nodes always runs today's engine. It exists while both engines do, so that
 * the same tests run on each; nothing in the server, the image or the examples sets it.
 */
final class EngineSwitch {

    /**
     * The system property.
     */
    static final String PROPERTY = "dc.engine";
    private static final String NODES = "nodes";
    private static final String MODEL = "model";

    private EngineSwitch() {
    }

    /**
     * Whether a worker built from a model runs on the engine that runs the model.
     *
     * @return {@code true} for {@code model}, {@code false} for {@code nodes} or no setting
     * @throws IllegalStateException if the property names another engine
     */
    static boolean runsTheModel() {
        String engine = System.getProperty(PROPERTY, NODES);
        return switch (engine) {
            case NODES -> false;
            case MODEL -> true;
            default -> throw new IllegalStateException("The development switch " + PROPERTY + " is '" + engine
                    + "': it is " + NODES + " (today's engine) or " + MODEL + " (the engine that runs the model)");
        };
    }
}
