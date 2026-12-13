package io.descoped.dc.core.fetch;

import io.descoped.dc.api.fetch.BodyTooLargeException;
import io.descoped.dc.api.fetch.FetchRequest;
import io.descoped.dc.api.fetch.Fetched;
import io.descoped.dc.api.fetch.Fetcher;
import io.descoped.dc.api.fetch.FetcherContext;
import io.descoped.dc.api.fetch.FetcherOption;
import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.api.fetch.FetchInfo;
import io.descoped.dc.api.function.ArgumentType;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.core.document.TempFileBodyHandler;
import io.descoped.dc.core.http.Client;
import io.descoped.dc.core.http.Request;
import io.descoped.dc.core.http.Response;
import io.descoped.dc.testkit.contract.ContractSite;
import io.descoped.dc.testkit.contract.FetcherContract;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/*
 * dc's own fetcher, http, holds to the contract of a fetcher. It is not a provider: the engine sends each attempt of a
 * request without `fetch with` with the worker's Client, as RequestSender does. Here that is a Fetcher: the Client built
 * as a worker builds it by default (redirects not followed), each attempt sent and awaited for at most the request
 * timeout, cancelled when it is not awaited any more, its body in memory or, as for an item stream, in the file of a
 * TempFileBodyHandler.
 */
class HttpFetcherContractTest extends FetcherContract {

    // the option that puts the body in a file, as an item stream does
    static final String FILE = "file";

    @Override
    protected FetcherProvider provider() {
        return new Http();
    }

    @Override
    protected Optional<Map<String, Object>> options(Ask ask, ContractSite site) {
        return Optional.of(ask == Ask.FILE ? Map.of(FILE, true) : Map.of());
    }

    @Override
    protected boolean sendsRequests() {
        return true;
    }

    @Override
    protected boolean makesRequestsOfItsOwn() {
        // http sends the one request dc gives it
        return false;
    }

    // the client (core.http), its body handlers (core.document), and the JDK's client, as far as it logs
    @Override
    protected List<String> loggers() {
        return List.of("io.descoped.dc.core.fetch", "io.descoped.dc.core.http", "io.descoped.dc.core.document",
                "jdk.httpclient", "jdk.internal.httpclient");
    }

    // http as a provider of fetchers
    static final class Http implements FetcherProvider {

        @Override
        public String name() {
            return FetchInfo.HTTP;
        }

        @Override
        public FeatureVersion version() {
            return FeatureVersion.of(1);
        }

        @Override
        public String meaning() {
            return "dc's own fetcher, part of api 1.";
        }

        @Override
        public List<FetcherOption> options() {
            return List.of(new FetcherOption(FILE, ArgumentType.BOOLEAN, "whether the body goes to a file", false));
        }

        @Override
        public Fetcher open(FetcherContext context) {
            return new HttpFetcher(Client.newClientBuilder().connectTimeout(context.timeout()).build(), context);
        }
    }

    // an attempt sent with the Client and awaited as the engine awaits it
    record HttpFetcher(Client client, FetcherContext context) implements Fetcher {

        @Override
        public Fetched fetch(FetchRequest fetch) throws IOException, InterruptedException {
            Request.Builder builder = Request.newRequestBuilder().url(fetch.url().toString()).GET();
            fetch.headers().forEach((name, values) -> values.forEach(value -> builder.header(name, value)));
            Request request = builder.build();
            TempFileBodyHandler file = Boolean.TRUE.equals(fetch.options().get(FILE)) ? TempFileBodyHandler.ofFile()
                    : null;
            CompletableFuture<Response> sent = file == null ? client.sendAsync(request)
                    : client.sendAsync(request, file);
            Response response;
            try {
                response = sent.get(context.timeout().toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                sent.cancel(true);
                dispose(file);
                throw e;
            } catch (TimeoutException e) {
                sent.cancel(true);
                dispose(file);
                throw new IOException("The request took longer than its timeout", e);
            } catch (ExecutionException e) {
                dispose(file);
                throw new IOException("The request failed", e.getCause());
            }
            // dc's own handlers count a body as it comes, in RequestSender; here the answer is held to the most once in
            long size = file == null ? response.body().length : Files.size(file.getFile());
            if (size > context.maxBodyBytes()) {
                dispose(file);
                throw new BodyTooLargeException("The body is over the most of a body");
            }
            String contentType = response.headers().firstValue("content-type").orElse(null);
            URI url = URI.create(response.url());
            return file == null
                    ? Fetched.bytes(url, OptionalInt.of(response.statusCode()), response.headers().asMap(), contentType,
                    response.body(), Map.of())
                    : Fetched.file(url, OptionalInt.of(response.statusCode()), response.headers().asMap(), contentType,
                    file.getFile(), Map.of());
        }

        private static void dispose(TempFileBodyHandler file) {
            if (file != null) {
                file.dispose();
            }
        }

        @Override
        public void close() {
            client.close();
        }
    }
}
