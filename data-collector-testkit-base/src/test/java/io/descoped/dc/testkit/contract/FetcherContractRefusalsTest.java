package io.descoped.dc.testkit.contract;

import io.descoped.dc.api.fetch.AdmissionRefusedException;
import io.descoped.dc.api.fetch.AdmittedRequest;
import io.descoped.dc.api.fetch.BodyTooLargeException;
import io.descoped.dc.api.fetch.FetchRequest;
import io.descoped.dc.api.fetch.Fetched;
import io.descoped.dc.api.fetch.Fetcher;
import io.descoped.dc.api.fetch.FetcherContext;
import io.descoped.dc.api.fetch.FetcherOption;
import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.api.model.FeatureVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.opentest4j.AssertionFailedError;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/*
 * The fetcher contract refuses a fetcher that does what dc relies on it not to: each test runs one test of the contract
 * against a made fetcher that does the wrong thing and expects the contract to fail, and against the same fetcher doing
 * the right thing, which it expects to pass.
 */
class FetcherContractRefusalsTest {

    // how the made fetcher goes wrong
    private enum Way {
        // does right
        RIGHT,
        // tells the answer of a request of its own, and gives its place back, when it is closed
        GIVES_BACK_AT_CLOSE,
        // reads a body whole, whatever the most of a body is
        READS_ANY_BODY
    }

    private record Provider(Way way) implements FetcherProvider {

        @Override
        public String name() {
            return "made";
        }

        @Override
        public FeatureVersion version() {
            return new FeatureVersion(1, 0);
        }

        @Override
        public String meaning() {
            return "A fetcher made to go wrong.";
        }

        @Override
        public List<FetcherOption> options() {
            return List.of();
        }

        @Override
        public Fetcher open(FetcherContext context) {
            return new Made(way, context);
        }
    }

    // GETs the URL with the JDK's own client, and for the page that asks for a script sends that request too, as a
    // browser does, admitted by dc first
    private static final class Made implements Fetcher {

        private final Way way;
        private final FetcherContext context;
        private final List<Runnable> toTell = new ArrayList<>();

        Made(Way way, FetcherContext context) {
            this.way = way;
            this.context = context;
        }

        @Override
        public Fetched fetch(FetchRequest request) throws IOException, InterruptedException {
            Answer page = get(request.url());
            if (request.url().getPath().equals("/own")) {
                URI script = request.url().resolve("/own.js");
                AdmittedRequest admitted;
                try {
                    admitted = context.admit(request, script, "GET", context.timeout());
                } catch (AdmissionRefusedException e) {
                    return page.fetched(request.url());
                }
                Answer sent = get(script);
                if (way == Way.GIVES_BACK_AT_CLOSE) {
                    toTell.add(() -> admitted.answered(sent.status, Map.of(), new byte[0]));
                } else {
                    admitted.answered(sent.status, Map.of(), new byte[0]);
                }
            }
            return page.fetched(request.url());
        }

        @Override
        public void close() {
            toTell.forEach(Runnable::run);
        }

        private Answer get(URI url) throws IOException {
            HttpURLConnection connection = (HttpURLConnection) url.toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            try (InputStream in = connection.getInputStream()) {
                byte[] body = in.readAllBytes();
                if (way != Way.READS_ANY_BODY && body.length > context.maxBodyBytes()) {
                    throw new BodyTooLargeException("The body is over the most of " + context.maxBodyBytes());
                }
                return new Answer(connection.getResponseCode(), connection.getContentType(), body);
            } finally {
                connection.disconnect();
            }
        }
    }

    private record Answer(int status, String contentType, byte[] body) {

        Fetched fetched(URI url) {
            return Fetched.bytes(url, OptionalInt.of(status), Map.of(), contentType, body, Map.of());
        }
    }

    // the contract of a made fetcher, which asks the site for what a test needs
    private static final class MadeContract extends FetcherContract {

        private final Way way;

        MadeContract(Way way) {
            this.way = way;
        }

        @Override
        protected FetcherProvider provider() {
            return new Provider(way);
        }

        @Override
        protected Optional<Map<String, Object>> options(Ask ask, ContractSite site) {
            return switch (ask) {
                case PAGE, OWN -> Optional.of(Map.of());
                default -> Optional.empty();
            };
        }

        @Override
        protected boolean sendsRequests() {
            return true;
        }

        @Override
        protected boolean makesRequestsOfItsOwn() {
            return true;
        }
    }

    private interface Check {

        void run(MadeContract contract) throws Exception;
    }

    // runs one test of the contract of a made fetcher, as the test runner runs it
    private static void run(Way way, Check check, boolean refused) {
        MadeContract contract = new MadeContract(way);
        contract.startSite();
        try {
            Executable test = () -> check.run(contract);
            if (refused) {
                assertThrows(AssertionFailedError.class, test);
            } else {
                assertDoesNotThrow(test);
            }
        } finally {
            try {
                contract.stopSite();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    @Test
    void aFetcherThatGivesBackItsRequestOnlyWhenItIsClosedIsRefused() {
        run(Way.GIVES_BACK_AT_CLOSE, MadeContract::thatARequestOfItsOwnWaitsForDcsHostLimiter, true);
    }

    @Test
    void aFetcherThatGivesBackItsRequestBeforeItsFetchReturnsPasses() {
        run(Way.RIGHT, MadeContract::thatARequestOfItsOwnWaitsForDcsHostLimiter, false);
    }

    @Test
    void aFetcherThatReadsABodyWhateverTheMostIsRefused() {
        run(Way.READS_ANY_BODY, MadeContract::thatABodyOverTheMostIsRefused, true);
    }

    @Test
    void aFetcherThatStopsAtTheMostOfABodyPasses() {
        run(Way.RIGHT, MadeContract::thatABodyOverTheMostIsRefused, false);
    }
}
