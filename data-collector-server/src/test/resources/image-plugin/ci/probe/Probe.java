package ci.probe;

import io.descoped.dc.api.function.FunctionProvider;
import io.descoped.dc.api.function.ProvidedFunction;
import io.descoped.dc.api.model.FeatureVersion;

import java.util.List;
import java.util.Map;

public final class Probe implements FunctionProvider {

    @Override
    public String name() {
        return "probe";
    }

    @Override
    public FeatureVersion version() {
        return FeatureVersion.of(1);
    }

    @Override
    public String meaning() {
        return "The functions of CI's test plug-in.";
    }

    @Override
    public Map<String, ProvidedFunction> functions() {
        return Map.of("version", new ProvidedFunction("The version of the plug-in.", List.of(), "text",
                arguments -> "1"));
    }
}
