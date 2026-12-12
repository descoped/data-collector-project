package io.descoped.dc.integration.signing;

import io.descoped.dc.api.function.ArgumentType;
import io.descoped.dc.api.function.ProvidedFunction;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.signing.ProvidedSigner;
import io.descoped.dc.api.signing.SignerProvider;

import java.util.List;
import java.util.Map;

/**
 * Gives the signer {@code typed.media}, the feature {@code typed 1}, which adds the {@code Accept} it is given, as a
 * signer of an API that wants a media type of its own does.
 */
public final class TestAcceptSigners implements SignerProvider {

    @Override
    public String name() {
        return "typed";
    }

    @Override
    public FeatureVersion version() {
        return FeatureVersion.of(1);
    }

    @Override
    public String meaning() {
        return "Adds the Accept it is given, for the tests of what a signer's headers replace.";
    }

    @Override
    public Map<String, ProvidedSigner> signers() {
        return Map.of("media", new ProvidedSigner("Adds the Accept it is given.",
                List.of(new ProvidedFunction.Argument("type", ArgumentType.TEXT, "the media type")),
                List.of("Accept"),
                (_, arguments) -> Map.of("Accept", String.valueOf(arguments.get("type")))));
    }
}
