package io.descoped.dc.samples.enhetsregisteret;

import com.fasterxml.jackson.databind.JsonNode;
import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.Builders;
import io.descoped.dc.api.Specification;
import io.descoped.dc.api.handler.QueryFeature;
import io.descoped.dc.api.http.Client;
import io.descoped.dc.api.http.Request;
import io.descoped.dc.api.http.Response;
import io.descoped.dc.api.node.JqPath;
import io.descoped.dc.api.node.builder.JqPathBuilder;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.api.util.JsonParser;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.handler.Queries;
import io.descoped.dc.test.plan.PlanSteps;
import io.descoped.rawdata.api.RawdataClient;
import io.descoped.rawdata.api.RawdataClientInitializer;
import io.descoped.rawdata.api.RawdataConsumer;
import io.descoped.rawdata.api.RawdataMessage;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static io.descoped.dc.api.Builders.console;
import static io.descoped.dc.api.Builders.status;

//https://data.brreg.no/enhetsregisteret/api/docs/index.html
class EnhetsregisteretWorkerTest {

    static final DynamicConfiguration configuration = DynamicConfiguration.builder()
            .value("content.stream.connector", "rawdata")
            .value("rawdata.client.provider", "filesystem")
            .value("data.collector.worker.threads", "20")
            .value("rawdata.topic", "enhetsregister")
            .value("local-temp-folder", "target/avro/temp")
            .value("filesystem.storage-folder", "target/avro/rawdata-store")
            .value("avro-file.max.seconds", "60")
            .value("avro-file.max.bytes", Long.toString(512 * 1024 * 1024)) // 512 MiB
            .value("avro-file.sync.interval", Long.toString(200))
            .value("listing.min-interval-seconds", "0")
            .environment("DC_")
            .build();

    // the example file, as the server would run it (ExampleSpecifications)
    static final SpecificationBuilder specificationBuilder = ExampleSpecifications.load("enhetsregisteret-test");

    @Tag("live")
    @Test
    void thatWorkerCollectEnhetsregisteret() {
        Worker.newBuilder()
                .configuration(configuration.asMap())
                .stopAtNumberOfIterations(5)
                .printConfiguration()
                .specification(specificationBuilder)
                .build()
                .run();
    }

    @Disabled("Reads the local store that thatWorkerCollectEnhetsregisteret writes; run it by hand after that test")
    @Test
    void consumeLocalRawdataStore() {
        try (RawdataClient client = ProviderConfigurator.configure(RawdataClientInitializer.class, configuration.find("rawdata.client.provider").orElse(null), configuration.asMap())) {
            try (RawdataConsumer consumer = client.consumer(configuration.find("rawdata.topic").orElse(null))) {
                RawdataMessage message;
                while ((message = consumer.receive(1, TimeUnit.SECONDS)) != null) {
                    System.out.printf("position: %s%n--> %s%n", message.position(), new String(message.get("enhet")));
                }
            }
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Tag("live")
    @Test
    void thatGetFetchOnePage() {
        Worker.newBuilder()
                .configuration(Map.of(
                        "content.stream.connector", "rawdata",
                        "rawdata.client.provider", "memory")
                )
                .specification(Specification.start("ONE-PAGE", "One page", "onePage")
                        .function(Builders.get("onePage")
                                .url("https://data.brreg.no/enhetsregisteret/api/enheter/?page=1&size=20")
                                .validate(status().success(200))
                                .pipe(console())
                        ))
                .printConfiguration()
                .build()
                .run();
    }

    @Tag("live")
    @Test
    void thatEndpointReturnsSomeStuff() {
        // fetch page document
        Request request = Request.newRequestBuilder()
                .GET()
                .url("https://data.brreg.no/enhetsregisteret/api/enheter")
                .build();
        Response response = Client.newClient().send(request);
        JsonParser jsonParser = JsonParser.createJsonParser();
        JsonNode rootNode = jsonParser.fromJson(new String(response.body()), JsonNode.class);
        //System.out.printf("%s%n", jsonParser.toPrettyJSON(rootNode));

        // get page number
        {
            JqPath jqPathPageNumber = new JqPathBuilder(".page.number").build();
            QueryFeature queryPageNumber = Queries.from(PlanSteps.of(jqPathPageNumber));
            String pageNumber = queryPageNumber.evaluateStringLiteral(rootNode);
            System.out.printf("page-number: %s%n", pageNumber);
        }

        // fetch page containing an array of enheter (units)
        // split the array, so we can construct all Jq-queries in order to tell the data collector how to do that
        {
            JqPath jqPathEnhetArray = new JqPathBuilder("._embedded.enheter[]").build();
            QueryFeature queryEnhetEntryArray = Queries.from(PlanSteps.of(jqPathEnhetArray));
            List<?> enhetList = queryEnhetEntryArray.evaluateList(rootNode);
            System.out.printf("entries: %s%n", enhetList.size());
        }
    }

}