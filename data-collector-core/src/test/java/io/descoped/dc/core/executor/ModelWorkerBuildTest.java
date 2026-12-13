package io.descoped.dc.core.executor;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.core.TextModels;
import io.descoped.dc.core.credential.CredentialStore;
import io.descoped.dc.core.http.Client;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The build of a worker from a model: the refusals of {@code build()}, and a model that names no certificate is built
 * with a source of certificates.
 */
class ModelWorkerBuildTest {

    // a feed of a test's own, with a topic and a call
    static final String PAGES = """
            specification TEST "paging" {
              uses api 1, jq 1
              topic "topic"

              feed events "http://localhost/events?position=${position}" {
                start position = 1
                items jq '.entries[]' key jq '.id' {
                  store entry
                  call event(id = jq '.id')
                }
                next position = jq '.next'
              }

              get event(id) "http://localhost/events/${id}" {
                store event
              }
            }
            """;

    @Test
    void aProcessorNoProviderGivesIsRefusedWithTheSameMessage() {
        Specification model = TextModels.read("""
                specification processing "an unknown processor" {
                  uses api 1
                  topic "processing"

                  get list "http://localhost/list" {
                    call other()
                    process "com.example.First"
                  }

                  get other "http://localhost/other" {
                    process "com.example.Second" yields value
                  }
                }
                """);

        Worker.WorkerBuilder builder = Worker.newBuilder().specification(model);
        UnresolvedNameException refused = assertThrows(UnresolvedNameException.class, builder::build);

        assertEquals(UnresolvedNameException.UNKNOWN_PROCESSOR, refused.code());
        // the walk from the start function reaches the called function's process first
        assertTrue(refused.getMessage().contains("com.example.Second"), refused.getMessage());
        assertFalse(refused.getMessage().contains("com.example.First"), refused.getMessage());
    }

    @Test
    void aWorkerThreadsSettingBelowOneIsRefused() {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(TextModels.read(PAGES))
                .configuration(Map.of("data.collector.worker.threads", "0"));

        assertThrows(IllegalArgumentException.class, builder::build);
    }

    // a certificate source without a bundle name is no refusal for a model that names no certificate: the worker has
    // a client without a certificate
    @Test
    void aModelThatNamesNoCertificateIsBuiltWithACertificateSourceAndNoBundleName(@TempDir Path certificates) {
        Worker worker = Worker.newBuilder()
                .specification(TextModels.read(PAGES))
                .buildCertificateFactory(certificates)
                .build();

        assertTrue(worker.services().contains(Client.class));
        assertEquals("topic", worker.topic());
    }

    // every build() has services of its own: a worker closes the secrets client of its own credentials, and a processor
    // is made from its own worker's services, never from those of a worker built later from the same builder
    @Test
    void twoWorkersOfOneBuilderHaveServicesOfTheirOwn() {
        Worker.WorkerBuilder builder = Worker.newBuilder().specification(TextModels.read(PAGES));

        Worker first = builder.build();
        Worker second = builder.build();

        assertNotSame(first.services(), second.services());
        assertNotSame(first.services().get(CredentialStore.class), second.services().get(CredentialStore.class));
        assertNotSame(first.services().get(Client.class), second.services().get(Client.class));
    }

    // the certificate a model names is read for that build alone: the next model the builder is given names its own
    @Test
    void theCertificateOfOneModelIsNotKeptForTheNextBuild(@TempDir Path certificates) {
        Worker.WorkerBuilder builder = Worker.newBuilder().buildCertificateFactory(certificates);
        Specification secured = TextModels.read("""
                specification test "secured" {
                  uses api 1, jq 1
                  topic "topic"
                  source "https://localhost" {
                    certificate "absent"
                  }

                  get page "https://localhost/" {
                  }
                }
                """);

        UnresolvedNameException refused = assertThrows(UnresolvedNameException.class,
                () -> builder.specification(secured).build());
        assertEquals(UnresolvedNameException.UNKNOWN_BUNDLE, refused.code());

        Worker second = builder.specification(TextModels.read(PAGES)).build();

        assertTrue(second.services().contains(Client.class));
    }
}
