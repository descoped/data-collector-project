package io.descoped.dc.testkit.engine;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.testkit.BuiltWorker;
import io.descoped.dc.testkit.CaseWorkers;
import io.descoped.dc.testkit.Run;
import io.descoped.dc.testkit.SpecificationCase;

import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * What dc's own tests reach of a case's worker, which the kit never gives out: the worker's builder and the worker.
 * Not in the kit's jar: compiled only where dc's tests use it (data-collector-testkit/src/engine/java, which core and
 * the integration tests compile), so a plug-in's tests have nothing of it to reach, on the module path or the class
 * path.
 */
public final class CaseEngine {

    private CaseEngine() {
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
        CaseWorkers.customize(specificationCase, (builder, store) -> customization.accept(builder));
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
        CaseWorkers.customize(specificationCase, Objects.requireNonNull(customization, "customization"));
    }

    /**
     * Does something with every worker the case builds from now on, once it is built.
     *
     * @param specificationCase the case
     * @param built             what it does with the worker
     */
    public static void onBuilt(SpecificationCase specificationCase, Consumer<Worker> built) {
        CaseWorkers.onBuilt(specificationCase, Objects.requireNonNull(built, "built"));
    }

    /**
     * Forgets what the tests gave a case, which a case of dc's tests does when it closes.
     *
     * @param specificationCase the case
     */
    public static void forget(SpecificationCase specificationCase) {
        CaseWorkers.forget(specificationCase);
    }

    /**
     * The worker of a built worker.
     *
     * @param built the built worker
     * @return dc's worker
     */
    public static Worker worker(BuiltWorker built) {
        return CaseWorkers.worker(built);
    }

    /**
     * The worker of a run.
     *
     * @param run the run
     * @return dc's worker
     */
    public static Worker worker(Run run) {
        return CaseWorkers.worker(run);
    }
}
