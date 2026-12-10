package io.descoped.dc.core.executor;

import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.ModelChecks;
import io.descoped.dc.core.compile.CompiledModel;
import io.descoped.dc.core.language.LanguageFeatures;
import io.descoped.dc.dsl.language.Language;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The check of the model of a specification: the compile of the model, and nothing else: the
 * checks on the model ({@link ModelChecks}), the limits of dc, the texts and queries a run evaluates, and the variables
 * they read, each set where it is read. The check
 * builds no worker, opens no topic, makes no HTTP client and resolves no processor or certificate bundle, so it can be
 * run on any model, as often as wanted. {@link Worker.WorkerBuilder#build()} runs the same check and refuses a model
 * it finds an error in, so a model the check accepts is never refused by {@code build()} for a diagnostic.
 * <p>
 * Every diagnostic has an address in the model's terms: a function's id, the index path of a step through the steps
 * of its function, and the parts down to what is wrong, with the field the component of that part.
 */
public final class SpecificationCheck {

    private final CompiledModel compiledModel;

    private SpecificationCheck(CompiledModel compiledModel) {
        this.compiledModel = compiledModel;
    }

    /**
     * Checks the model of a specification. A step of the compile runs only when the one before it found no error, so
     * such an error hides what a later step would find; the warnings of an earlier step come first.
     *
     * @param model the model of the specification
     * @return the check
     * @throws NullPointerException if the model is {@code null}
     */
    public static SpecificationCheck of(Specification model) {
        return of(model, Map.of());
    }

    /**
     * Checks the model of a specification that a task runs with values given for its parameters
     * ({@link Worker.WorkerBuilder#parameter(String, String)}): a name that is not a parameter of the specification,
     * and a value that does not read as the type of its parameter's default, is an error. {@link #of(Specification)}
     * checks a model with the defaults of its parameters.
     *
     * @param model      the model of the specification
     * @param parameters the values given for its parameters, as text
     * @return the check
     * @throws NullPointerException if the model or the values are {@code null}
     */
    public static SpecificationCheck of(Specification model, Map<String, String> parameters) {
        Objects.requireNonNull(model, "model");
        return new SpecificationCheck(CompiledModel.compile(model, parameters));
    }

    /**
     * The language dc reads a text in: the built-in features and every feature of the providers installed, query
     * languages, providers of functions and of signers, and fetchers. An application reads the text of a
     * specification in it ({@code SpecificationReader.read(file, text, SpecificationCheck.language())}), as the server
     * does, so that it reads a text as dc does. It is made once for the installed providers, and the same language is
     * given again while they are the same.
     *
     * @return the language
     * @throws IllegalStateException if the installed providers are refused, or cannot be one language with dc's own
     *                               features
     */
    public static Language language() {
        return LanguageFeatures.installed().language();
    }

    /**
     * The language dc reads a text in ({@link #language()}), with more connectors beside the installed ones, made anew
     * for each call: a tool or a connector's tests check the connector's words beside dc's with it, before the
     * connector is installed, and see each conflict the server would refuse it for.
     *
     * @param connectors the connectors to add
     * @return the language
     * @throws IllegalStateException if a connector is refused (its name is not a name, is one the language has or
     *                               another provider gives), or the features cannot be one language
     */
    public static Language language(List<ConnectorProvider> connectors) {
        return LanguageFeatures.installedWith(List.copyOf(connectors)).language();
    }

    /**
     * Every diagnostic of the check, in the order its steps found them. A call path in an address ends in the function
     * the diagnostic is in.
     *
     * @return the diagnostics, empty when the model has nothing to report
     */
    public List<Diagnostic> diagnostics() {
        return compiledModel.diagnostics();
    }

    /**
     * Whether a diagnostic is an error, so that the specification does not run.
     *
     * @return {@code true} when one is
     */
    public boolean hasErrors() {
        return diagnostics().stream().anyMatch(Diagnostic::isError);
    }

    // the compile of the model, its tables empty when it found an error
    CompiledModel compiledModel() {
        return compiledModel;
    }
}
