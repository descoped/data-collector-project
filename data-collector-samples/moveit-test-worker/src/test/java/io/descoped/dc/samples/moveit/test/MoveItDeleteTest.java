package io.descoped.dc.samples.moveit.test;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.http.Client;
import io.descoped.dc.core.util.CommonUtils;
import io.descoped.dc.dsl.Tokens;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.samples.ExampleSpecifications;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Set;
import java.util.TreeSet;

/**
 * This is a file population test case: it deletes the files of the MoveIt test folder with
 * {@code src/test/resources/specs/moveit-purge-spec.dc}, then uploads the files of {@code src/test/resources/tempFiles}
 * with {@link #UPLOAD}, one run for each file. The files must be text (UTF-8): the content of a file is written into
 * the text of the specification.
 * <p>
 * Pre-requisite:
 * <p>
 * Copy 'src/test/resources/application-sample.properties' to 'src/test/resources/application-ignore.properties' and
 * configure your username and password.
 */
public class MoveItDeleteTest {

    static final Logger LOG = LoggerFactory.getLogger(MoveItDeleteTest.class);

    static final DynamicConfiguration configuration = DynamicConfiguration.builder()
            .classpath("application-ignore.properties")
            .value("content.stream.connector", "rawdata")
            .value("rawdata.client.provider", "memory")
            .value("data.collector.worker.threads", "20")
            .value("data.collector.http.version", Client.Version.HTTP_1_1.name())
            .value("data.collector.http.followRedirects", Client.Redirect.ALWAYS.name())
            .build();

    /**
     * One file uploaded to the MoveIt test folder: an access token, the folder's id, then the file as a multipart form
     * part. The blanks are the file's name and its content, each written as a string, which a part fills in as every
     * value is.
     */
    static final String UPLOAD = """
            specification MOVEIT-UPLOAD-FILE "MoveIt upload file" {
              uses api 1, jq 1, xpath 1, regex 1
              topic "moveit-test-upload"

              parameter baseURL    = setting 'moveIt.server.url'
              parameter rootFolder = "/Home/moveitapi"
              parameter username   = setting 'moveIt.server.username'
              parameter password   = secret 'moveIt.server.password'

              post authorize "${baseURL}/api/v1/token" {
                body text "grant_type=password&username=${username}&password=${password}"
                call find-root-folder(accessToken = jq '.access_token')
              }

              get find-root-folder(accessToken) "${baseURL}/api/v1/folders" {
                header Authorization = "Bearer ${accessToken}"
                call upload-file(folderId = jq '.items[] | select(.path == $rootFolder) | .id' with { rootFolder })
              }

              post upload-file(folderId) "${baseURL}/api/v1/folders/${folderId}/files" {
                header Authorization = "Bearer ${accessToken}"
                part "file" file %s = %s
                accept 201
              }
            }
            """;

    @Disabled("Needs a MoveIt account (moveIt.server.url, username and password in application-override.properties); deletes files on the server")
    @Test
    void purgeAndUploadMoveItFiles() throws IOException {
        purgeMoveItFiles();
        uploadMoveItFiles();
    }

    void purgeMoveItFiles() {
        Worker.newBuilder()
                .configuration(configuration.asMap())
                .specification(ExampleSpecifications.read("moveit-purge-spec.dc", resource("/specs/moveit-purge-spec.dc")))
                .build()
                .run();
    }

    void uploadMoveItFiles() throws IOException {
        Path testDataPath = CommonUtils.currentPath().resolve("src/test/resources/tempFiles");
        if (!testDataPath.toFile().exists()) {
            LOG.trace("p: {}", testDataPath);
            throw new RuntimeException("Temp resource directory not found!");
        }

        Set<Path> uploadFiles = new TreeSet<>();
        Files.walkFileTree(testDataPath, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                uploadFiles.add(file);
                return FileVisitResult.CONTINUE;
            }
        });

        for (Path file : uploadFiles) {
            LOG.trace("{}", file);
            String content = Files.readString(file, StandardCharsets.UTF_8);
            createUploadWorker(file.getFileName().toString(), content).run();
        }
    }

    Worker createUploadWorker(String filename, String content) {
        return Worker.newBuilder()
                .specification(ExampleSpecifications.read("moveit-upload.dc", UPLOAD.formatted(string(filename), string(content))))
                .configuration(configuration.asMap())
                .build();
    }

    // a text written as a string of the language
    static String string(String text) {
        return Tokens.string(text).map(StringLiteral::written).orElseThrow();
    }

    static String resource(String name) {
        try (InputStream in = MoveItDeleteTest.class.getResourceAsStream(name)) {
            if (in == null) {
                throw new IllegalStateException(name + " not found");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
