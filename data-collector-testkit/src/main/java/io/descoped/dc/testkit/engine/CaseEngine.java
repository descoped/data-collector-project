package io.descoped.dc.testkit.engine;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.testkit.BuiltWorker;
import io.descoped.dc.testkit.Run;
import io.descoped.dc.testkit.SpecificationCase;

import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * What dc's own tests reach of a case's worker, which the kit's API never names: the worker's builder and the worker.
 * Not exported by the kit's module, so no plug-in's tests see it; dc's core compiles the kit's sources into its own
 * tests, and dc's samples run on the class path, where both reach it.
 */
public final class CaseEngine {

    /**
     * What the kit's case gives this class: set once, by the case's class.
     */
    public interface Access {

        /**
         * Adds what is done with the builder of every worker the case builds from now on, after the case's own
         * settings.
         *
         * @param specificationCase the case
         * @param customization     what it does with the builder and the store the worker writes to
         */
        void customize(SpecificationCase specificationCase,
                       BiConsumer<Worker.WorkerBuilder, ContentStore> customization);

        /**
         * Adds what is done with every worker the case builds from now on, once it is built.
         *
         * @param specificationCase the case
         * @param built             what it does with the worker
         */
        void onBuilt(SpecificationCase specificationCase, Consumer<Worker> built);

        /**
         * The worker of a built worker.
         *
         * @param built the built worker
         * @return dc's worker
         */
        Worker worker(BuiltWorker built);

        /**
         * The worker of a run.
         *
         * @param run the run
         * @return dc's worker
         */
        Worker worker(Run run);
    }

    private static volatile Access access;

    private CaseEngine() {
    }

    /**
     * Sets what the case gives; the case's class does, once.
     *
     * @param given the access
     */
    public static synchronized void access(Access given) {
        if (access != null) {
            throw new IllegalStateException("The case's access is set");
        }
        access = Objects.requireNonNull(given, "given");
    }

    /**
     * Gives the builder of every worker the case builds from now on what a test gives it, such as a resolver or a
     * destination check of its own.
     *
     * @param specificationCase the case
     * @param customization     what it does with the builder
     * @param <C>               the case's type
     * @return the case
     */
    public static <C extends SpecificationCase> C worker(C specificationCase,
                                                         Consumer<Worker.WorkerBuilder> customization) {
        Objects.requireNonNull(customization, "customization");
        access().customize(specificationCase, (builder, store) -> customization.accept(builder));
        return specificationCase;
    }

    /**
     * Gives the builder of every worker the case builds from now on what a test gives it, with the store the worker
     * writes to.
     *
     * @param specificationCase the case
     * @param customization     what it does with the builder and the store
     */
    public static void customize(SpecificationCase specificationCase,
                                 BiConsumer<Worker.WorkerBuilder, ContentStore> customization) {
        access().customize(specificationCase, Objects.requireNonNull(customization, "customization"));
    }

    /**
     * Does something with every worker the case builds from now on, once it is built.
     *
     * @param specificationCase the case
     * @param built             what it does with the worker
     */
    public static void onBuilt(SpecificationCase specificationCase, Consumer<Worker> built) {
        access().onBuilt(specificationCase, Objects.requireNonNull(built, "built"));
    }

    /**
     * The worker of a built worker.
     *
     * @param built the built worker
     * @return dc's worker
     */
    public static Worker worker(BuiltWorker built) {
        return access().worker(built);
    }

    /**
     * The worker of a run.
     *
     * @param run the run
     * @return dc's worker
     */
    public static Worker worker(Run run) {
        return access().worker(run);
    }

    private static Access access() {
        if (access == null) {
            // the case's class sets it when it is initialized
            try {
                Class.forName(SpecificationCase.class.getName(), true, SpecificationCase.class.getClassLoader());
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException("The case's class is not found", e);
            }
        }
        return Objects.requireNonNull(access, "the case's access");
    }
}
