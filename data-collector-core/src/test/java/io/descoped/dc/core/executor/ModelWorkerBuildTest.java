package io.descoped.dc.core.executor;

import io.descoped.dc.api.http.Client;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.core.SpecificationSource;
import io.descoped.dc.dsl.model.SpecificationReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The build of a worker from a model: the refusals of {@code build()} are the same on both engines, and a model that
 * names no certificate is built with a source of certificates.
 */
class ModelWorkerBuildTest {

    @Test
    void aProcessorNoProviderGivesIsRefusedWithTheSameMessage() {
        Specification model = SpecificationReader.read("process.dc", """
                specification processing "an unknown processor" {
                  topic "processing"

                  get list "http://localhost/list" {
                    call other()
                    process "com.example.First"
                  }

                  get other "http://localhost/other" {
                    process "com.example.Second" yields value
                  }
                }
                """).specification();

        UnresolvedNameException refused = assertThrows(UnresolvedNameException.class,
                () -> Worker.newBuilder().specification(model).build());

        assertEquals(UnresolvedNameException.UNKNOWN_PROCESSOR, refused.code());
        // the walk from the start function reaches the called function's process first
        assertTrue(refused.getMessage().contains("com.example.Second"), refused.getMessage());
        assertFalse(refused.getMessage().contains("com.example.First"), refused.getMessage());
    }

    @Test
    void aWorkerThreadsSettingBelowOneIsRefusedAsTodaysPoolRefusesIt() {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(SpecificationSource.model(SpecificationSource.PAGE_TEST))
                .configuration(Map.of("data.collector.worker.threads", "0"));

        assertThrows(IllegalArgumentException.class, builder::build);
    }

    // a model always has a security configuration on today's engine, with or without a certificate, so a certificate
    // source without a bundle name is no refusal for a model: the worker has a client without a certificate
    @Test
    void aModelThatNamesNoCertificateIsBuiltWithACertificateSourceAndNoBundleName(@TempDir Path certificates) {
        Worker worker = Worker.newBuilder()
                .specification(SpecificationSource.model(SpecificationSource.PAGE_TEST))
                .buildCertificateFactory(certificates)
                .build();

        assertTrue(worker.context().services().contains(Client.class));
        assertEquals("topic", worker.topic());
    }
}
