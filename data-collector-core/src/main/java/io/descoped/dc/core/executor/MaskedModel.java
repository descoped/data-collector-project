package io.descoped.dc.core.executor;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.FunctionArgument;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.Setting;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.SpecificationDump;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Each;
import io.descoped.dc.api.model.api.Feed;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.LimitsFor;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.Signer;
import io.descoped.dc.api.model.api.Source;
import io.descoped.dc.api.model.api.Start;
import io.descoped.dc.api.model.api.Step;
import io.descoped.dc.api.model.api.StoreStep;
import io.descoped.dc.api.model.auth.JourneyLogin;
import io.descoped.dc.api.model.auth.LoginRequest;
import io.descoped.dc.api.model.auth.OAuthLogin;
import io.descoped.dc.api.model.auth.RequestLogin;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.model.crawl.SitemapUrl;
import io.descoped.dc.api.model.crawl.Within;
import io.descoped.dc.api.model.journey.BrowserStep;
import io.descoped.dc.api.model.journey.ByRequests;
import io.descoped.dc.api.model.journey.Click;
import io.descoped.dc.api.model.journey.GoTo;
import io.descoped.dc.api.model.journey.InBrowser;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.model.journey.JourneyRequest;
import io.descoped.dc.api.model.journey.SelectOption;
import io.descoped.dc.api.model.journey.TypeSecret;
import io.descoped.dc.api.model.journey.WaitFor;
import io.descoped.dc.core.security.Masking;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The text of a model of a specification for a log: its canonical text ({@link SpecificationDump}), with the value
 * masked of every header, parameter, claim and state entry whose name is secret, of every query parameter of a URL
 * whose name is secret, of every header a login gives, whatever its name, and of every argument of a signer that is
 * written as a literal. A secret written into another text (a URL's path, a body) is printed as written.
 */
final class MaskedModel {

    private static final Template MASK = new Template(Masking.MASK);

    private final Masking masking;

    private MaskedModel(Masking masking) {
        this.masking = masking;
    }

    /**
     * The text of a model for a log.
     *
     * @param model   the model
     * @param masking what decides, by its name, that a value is secret
     * @return the text, each line ended by a line feed
     */
    static String dump(Specification model, Masking masking) {
        return SpecificationDump.dump(new MaskedModel(masking).specification(model));
    }

    private Specification specification(Specification model) {
        Map<String, Function> functions = new LinkedHashMap<>();
        model.functions().forEach((id, function) -> functions.put(id, function(function)));
        Source source = model.source() == null ? null
                : new Source(url(model.source().url()), headers(model.source().headers()),
                model.source().certificate(), model.source().limits(), model.source().limitsFor().stream()
                .map(limits -> new LimitsFor(url(limits.origin()), limits.limits())).toList(),
                signer(model.source().signer()));
        return new Specification(model.id(), model.name(), model.uses(), model.topic(), values(model.parameters()),
                source, model.logins().stream().map(this::login).toList(), functions, model.start());
    }

    private Function function(Function function) {
        return switch (function) {
            // every component is named, so a new one cannot pass by the masking unseen
            // a fetcher's options are printed as written: one that reads a setting shows the setting's name only
            case Request(var id, var parameters, var method, var url, var login, var signer, var fetch, var headers,
                         var body, var retry, var accept, var steps) ->
                    new Request(id, parameters, method, url(url), login, signer(signer), fetch, headers(headers), body,
                            retry, accept, steps(steps));
            case Feed(var id, var parameters, var url, var login, var signer, var fetch, var headers, var retry,
                      var accept, var start, var steps, var next, var stop, var carry, var restart) ->
                    new Feed(id, parameters, url(url), login, signer(signer), fetch, headers(headers), retry, accept,
                            start(start), steps(steps), next, stop, carry, restart);
            // a crawl reads no secret (crawl.secret); its URLs are masked as every URL is
            case Crawl(var id, var url, var login, var fetch, var within, var sitemaps, var follow, var keep, var pages,
                       var revisit, var robotsAllow) ->
                    new Crawl(id, url(url), login, fetch, within.stream().map(line -> new Within(url(line.prefix()),
                            line.except().stream().map(this::url).toList())).toList(),
                            sitemaps.stream().map(source -> source instanceof SitemapUrl(var at)
                                    ? new SitemapUrl(url(at)) : source).toList(),
                            follow, keep, pages, revisit, robotsAllow.stream().map(this::url).toList());
            // a journey in a browser: its values read no secret (journey.secret), and a type names its secret only;
            // its URLs are masked as every URL is. A journey by requests: each request as a request function's
            case Journey(var id, InBrowser(var url, var fetch, var browserSteps), var steps) ->
                    new Journey(id, new InBrowser(url == null ? null : url(url), fetch,
                            browserSteps.stream().map(this::browserStep).toList()), steps(steps));
            case Journey(var id, ByRequests(var requests, var restart), var steps) ->
                    new Journey(id, new ByRequests(requests.stream().map(this::journeyRequest).toList(), restart),
                            steps(steps));
            // a connector's values are printed as written: one that reads a setting or a call, which only a slot it
            // keeps hidden holds (connector.hidden-value), shows the setting's name or the call only, and none reads a
            // secret (connector.secret)
            case Connector(var id, var feature, var login, var lines) -> new Connector(id, feature, login, lines);
        };
    }

    private JourneyRequest journeyRequest(JourneyRequest request) {
        return new JourneyRequest(request.method(), url(request.url()), request.login(), headers(request.headers()),
                signer(request.signer()), request.body(), request.retry(), request.accept(), request.next(),
                request.until());
    }

    private BrowserStep browserStep(BrowserStep step) {
        return switch (step) {
            case GoTo(var url) -> new GoTo(url(url));
            case WaitFor(WaitFor.Url(var url), var upTo) -> new WaitFor(new WaitFor.Url(url(url)), upTo);
            case TypeSecret _, Click _, SelectOption _, WaitFor _ -> step;
        };
    }

    private Start start(Start start) {
        return start.isRequest() ? Start.get(start.name(), url(start.url()), start.query()) : start;
    }

    // a login's headers are its secrets: every value masked; an oauth login's claims as the claims of a store are
    private Login login(Login login) {
        return switch (login) {
            case RequestLogin requests -> {
                Map<String, List<Value>> headers = new LinkedHashMap<>();
                requests.headers().forEach((name, values) -> headers.put(name, values.stream().<Value>map(_ -> MASK)
                        .toList()));
                yield new RequestLogin(requests.id(), requests.requests().stream().map(this::loginRequest).toList(),
                        headers, requests.origins());
            }
            case OAuthLogin oauth -> new OAuthLogin(oauth.id(), oauth.issuer(), oauth.clientId(),
                    oauth.client(), oauth.grant(), oauth.refreshToken(), oauth.journey(),
                    oauth.redirect() == null ? null : url(oauth.redirect()), oauth.scope(), oauth.level(),
                    oauth.resources(), values(oauth.claims()), oauth.audience(), oauth.binding(), oauth.profile(),
                    oauth.origins());
            case JourneyLogin journey -> journey;
        };
    }

    private LoginRequest loginRequest(LoginRequest request) {
        return new LoginRequest(request.method(), url(request.url()), request.login(), headers(request.headers()),
                signer(request.signer()), request.body(),
                request.retry(), request.accept(), request.next(), request.expires());
    }

    // a signer's arguments are secret: each that is not a name or a setting masked, since the name or the setting is
    // the text's and the value is not shown
    private static Signer signer(Signer signer) {
        if (signer == null) {
            return null;
        }
        Map<String, FunctionArgument> arguments = new LinkedHashMap<>();
        signer.arguments().forEach((name, argument) -> arguments.put(name,
                argument instanceof Reference || argument instanceof Setting ? argument : MASK));
        return new Signer(signer.provider(), signer.name(), arguments);
    }

    private List<Step> steps(List<Step> steps) {
        return steps.stream().map(this::step).toList();
    }

    private Step step(Step step) {
        return switch (step) {
            case StoreStep(var key, var state) -> new StoreStep(key, values(state));
            case Items(var split, var key, var variables, var steps) -> new Items(split, key, variables, steps(steps));
            case Each(var split, var steps) -> new Each(split, steps(steps));
            default -> step;
        };
    }

    private Map<String, List<Value>> headers(Map<String, List<Value>> headers) {
        Map<String, List<Value>> masked = new LinkedHashMap<>();
        headers.forEach((name, values) -> masked.put(name, masking.isSecret(name)
                ? values.stream().<Value>map(_ -> MASK).toList()
                : values));
        return masked;
    }

    private Map<String, Value> values(Map<String, Value> values) {
        Map<String, Value> masked = new LinkedHashMap<>();
        values.forEach((name, value) -> masked.put(name, masking.isSecret(name) ? MASK : value));
        return masked;
    }

    // a URL written as a template, with the value masked of every query parameter whose name is secret
    private Value url(Value url) {
        if (!(url instanceof Template(String text)) || text.indexOf('?') < 0) {
            return url;
        }
        int query = text.indexOf('?');
        return new Template(text.substring(0, query + 1) + Arrays.stream(text.substring(query + 1).split("&", -1))
                .map(this::parameter)
                .collect(Collectors.joining("&")));
    }

    private String parameter(String parameter) {
        int equals = parameter.indexOf('=');
        return equals >= 0 && masking.isSecret(parameter.substring(0, equals))
                ? parameter.substring(0, equals + 1) + Masking.MASK
                : parameter;
    }
}
