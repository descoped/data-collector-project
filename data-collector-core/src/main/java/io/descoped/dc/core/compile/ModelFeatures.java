package io.descoped.dc.core.compile;

import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.model.journey.ByRequests;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.core.language.LanguageFeatures;
import io.descoped.dc.dsl.api.ApiFeature;
import io.descoped.dc.dsl.auth.AuthFeature;
import io.descoped.dc.dsl.crawl.CrawlFeature;
import io.descoped.dc.dsl.journey.JourneyFeature;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.SpecCodes;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The conformance of a model to the features dc has, the first check of a specification: each feature its
 * {@code uses} names is one dc has, in a version dc reads ({@link SpecCodes#UNKNOWN_FEATURE},
 * {@link SpecCodes#UNKNOWN_VERSION}), the core is not named ({@link SpecCodes#CORE_NAMED}), and {@code api}, which
 * every specification uses, is named ({@link SpecCodes#NOT_IN_USES}), and so is {@code crawl} when the specification
 * has a crawl, {@code journey} when it has a journey, the connector of each function of a connector, and
 * {@code auth} when it has a login or a function that names one. A specification that fails here is
 * checked no further. That every query language and function provider the model uses is named is checked where
 * the queries and the values are ({@code ModelLimits}, {@code TextTable}). The diagnostics have no address; the field
 * is {@code uses[feature]}, or
 * {@code uses}, which the server places at the text.
 */
final class ModelFeatures {

    private ModelFeatures() {
    }

    /**
     * Checks the features a model uses.
     *
     * @param model    the model
     * @param features the features dc has
     * @return the errors; empty when there is none
     */
    static List<Diagnostic> check(Specification model, LanguageFeatures features) {
        List<Diagnostic> diagnostics = new ArrayList<>();
        usedFeatures(model, features, diagnostics);
        if (!model.uses().containsKey(ApiFeature.NAME)) {
            diagnostics.add(Diagnostic.error(SpecCodes.NOT_IN_USES, null, "uses", "The uses of the specification"
                    + " does not name api, which every specification uses: name it with its version, api "
                    + ApiFeature.VERSION.written()));
        }
        if (!model.uses().containsKey(CrawlFeature.NAME) && model.functions().values().stream()
                .anyMatch(Crawl.class::isInstance)) {
            diagnostics.add(Diagnostic.error(SpecCodes.NOT_IN_USES, null, "uses", "The specification has a crawl,"
                    + " which is a keyword of crawl, and its uses does not name crawl: name it with its version, crawl "
                    + CrawlFeature.VERSION.written()));
        }
        if (!model.uses().containsKey(JourneyFeature.NAME) && model.functions().values().stream()
                .anyMatch(Journey.class::isInstance)) {
            diagnostics.add(Diagnostic.error(SpecCodes.NOT_IN_USES, null, "uses", "The specification has a journey,"
                    + " which is a keyword of journey, and its uses does not name journey: name it with its version,"
                    + " journey " + JourneyFeature.VERSION.written()));
        }
        for (Function function : model.functions().values()) {
            if (function instanceof Connector connector && !model.uses().containsKey(connector.feature())) {
                diagnostics.add(Diagnostic.error(SpecCodes.NOT_IN_USES, StepAddress.of(connector.id()), "feature",
                        "The function " + connector.id() + " is of the connector " + connector.feature()
                                + ", and the uses of the specification does not name it: name it with its version"));
            }
        }
        if (!model.uses().containsKey(AuthFeature.NAME) && usesALogin(model)) {
            diagnostics.add(Diagnostic.error(SpecCodes.NOT_IN_USES, null, "uses", "The specification has a login,"
                    + " which is a keyword of auth, and its uses does not name auth: name it with its version, auth "
                    + AuthFeature.VERSION.written()));
        }
        return diagnostics;
    }

    // each feature the uses line names: not the core, one dc has, in a version it reads
    private static void usedFeatures(Specification model, LanguageFeatures features, List<Diagnostic> diagnostics) {
        for (Map.Entry<String, FeatureVersion> use : model.uses().entrySet()) {
            String name = use.getKey();
            String field = "uses[" + name + "]";
            Optional<Feature> feature = features.find(name);
            if (name.equals(CoreFeature.NAME)) {
                diagnostics.add(Diagnostic.error(SpecCodes.CORE_NAMED, null, field, "The uses of the specification"
                        + " names the core, which it never names: every specification uses the core"));
            } else if (feature.isEmpty()) {
                diagnostics.add(Diagnostic.error(SpecCodes.UNKNOWN_FEATURE, null, field, "The feature " + name
                        + " is not a feature dc has: it has " + has(features)));
            } else if (!LanguageFeatures.reads(feature.get(), use.getValue())) {
                diagnostics.add(Diagnostic.error(SpecCodes.UNKNOWN_VERSION, null, field, "dc has "
                        + feature.get().use() + ", which does not parse " + name + " " + use.getValue().written()
                        + ": a version parses a specification of its major, written for its minor or an earlier one"));
            }
        }
    }

    // a login, or a request or a feed that names one
    private static boolean usesALogin(Specification model) {
        return !model.logins().isEmpty() || model.functions().values().stream().anyMatch(function -> switch (function) {
            case Request request -> request.login() != null;
            case Feed feed -> feed.login() != null;
            case Crawl crawl -> crawl.login() != null;
            case Journey journey -> journey.walk() instanceof ByRequests requests
                    && requests.requests().stream().anyMatch(request -> request.login() != null);
            case Connector connector -> !connector.logins().isEmpty();
        });
    }

    private static String has(LanguageFeatures features) {
        return String.join(", ", features.features().stream()
                .filter(feature -> !feature.name().equals(CoreFeature.NAME))
                .map(Feature::use).toList());
    }
}
