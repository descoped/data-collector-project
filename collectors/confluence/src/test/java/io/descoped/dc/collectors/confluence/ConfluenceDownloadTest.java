package io.descoped.dc.collectors.confluence;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import javax.inject.Inject;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The download of an attachment: the gateway answers 302 and the file is at another host (ConfluenceFiles). dc follows
 * the redirect itself, and the login's Bearer goes to the gateway only, never to the file host; the file is stored
 * under the attachment's position, with the final URL and the one redirect in its manifest; an attachment over the most
 * of a body is stored without its file. A file host that wants the Bearer anyway, which Atlassian's files do not
 * settle, fails the run and gets no token.
 */
@ExtendWith(TestServerExtension.class)
class ConfluenceDownloadTest {

    static final String DOWNLOAD = "/child/attachment/";

    @Inject
    TestServer testServer;

    @TempDir
    Path secretsDir;

    @BeforeEach
    void reset() {
        ConfluenceSources.reset();
    }

    // the positions of a snapshot, each with its lines
    static Map<String, String> blocks(String snapshot) {
        Map<String, String> blocks = new LinkedHashMap<>();
        for (String block : snapshot.split("(?m)^position ")) {
            if (!block.isEmpty()) {
                int end = block.indexOf('\n');
                blocks.put(block.substring(0, end), block.substring(end + 1));
            }
        }
        return blocks;
    }

    static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    String harvest(String specification) throws Exception {
        Map<String, String> configuration = Harvest.configuration(testServer, secretsDir, Map.of());
        try (ContentStore contentStore = Harvest.store(configuration)) {
            Harvest.run(specification, configuration, contentStore, Map.of(), null);
            return Harvest.snapshot(contentStore, Harvest.TOPIC);
        }
    }

    // what each text keeps from the file host: nothing of the login, and each file under its attachment's position
    void assertDownloads(String snapshot, String bearer) throws Exception {
        List<ConfluenceFiles.Seen> hostSeen = ConfluenceSources.files().seen();
        assertEquals(5, hostSeen.size(), hostSeen.toString());
        for (ConfluenceFiles.Seen request : hostSeen) {
            assertEquals(null, request.authorization(), "the file host got no Authorization: " + request);
            assertEquals(200, request.status());
            assertTrue(request.target().startsWith("/media/") && request.target().contains("?token=ft-"), request.target());
        }
        // the gateway got the Bearer on each request, the download's among them, and sent each to the file host
        List<ConfluenceSimulator.Seen> downloads = ConfluenceSources.confluence().seen().stream()
                .filter(request -> request.target().contains(DOWNLOAD)).toList();
        assertEquals(5, downloads.size());
        for (ConfluenceSimulator.Seen request : downloads) {
            assertEquals(302, request.status());
            assertEquals(bearer, request.authorization());
        }
        assertTrue(ConfluenceSources.confluence().seen().stream().allMatch(request -> bearer.equals(request.authorization())));

        // no secret reaches the stream
        for (String secret : List.of(AtlassianIssuer.CLIENT_SECRET, ConfluenceSimulator.SCOPED_TOKEN, "sim-atlassian-token")) {
            assertFalse(snapshot.contains(secret), secret);
        }
        Map<String, String> blocks = blocks(snapshot);
        // the attachment over the most of a body has its entry and no file; its size tells why
        String large = blocks.get("attachment/att600006/1/current");
        assertNotNull(large);
        assertFalse(large.contains("content file "), large);
        assertTrue(large.contains("content attachment "));
        // so has the one whose listing gives no size, which is not taken for a small file
        String unsized = blocks.get("attachment/att600007/1/current");
        assertNotNull(unsized);
        assertFalse(unsized.contains("content file "), unsized);
        // the other five have the bytes of their version, and say where they came from
        Map<String, String> expected = Map.of(
                "attachment/att600001/1/current", "Simulated file architecture.png, version 1\n",
                "attachment/att600002/2/current", "Simulated file handbook.pdf, version 2\n",
                "attachment/att600003/1/current", "Simulated file release-checklist.txt, version 1\n",
                "attachment/att600004/1/archived", "Simulated file contract-template.docx, version 1\n",
                "attachment/att600005/1/current", "Simulated file announcement.txt, version 1\n");
        for (Map.Entry<String, String> file : expected.entrySet()) {
            String block = blocks.get(file.getKey());
            assertNotNull(block, file.getKey());
            String bytes = file.getValue();
            assertTrue(block.contains("content file sha256:" + sha256(bytes.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                    + " " + bytes.length() + " bytes"), block);
            // a redirect to another origin is stored by its origin alone: the file host's path and token are not
            assertTrue(block.contains("\"final-url\":\"https://files.simulated.test/****\""), block);
            assertFalse(block.contains("token=") || block.contains("/media/"), block);
            assertTrue(block.contains("\"redirects\":1"), block);
            assertTrue(block.contains("/download?version="), block);
        }
    }

    @Test
    @Timeout(120)
    void theBearerOfTheServiceAccountNeverReachesTheFileHost() throws Exception {
        String snapshot = harvest(Harvest.OAUTH);
        // one token for the whole run
        assertEquals(1, ConfluenceSources.issuer().issued());
        assertDownloads(snapshot, "Bearer sim-atlassian-token-1");
    }

    @Test
    @Timeout(120)
    void theScopedTokenNeverReachesTheFileHostEither() throws Exception {
        String snapshot = harvest(Harvest.TOKEN);
        assertDownloads(snapshot, "Bearer " + ConfluenceSimulator.SCOPED_TOKEN);
    }

    // the case the documentation leaves open: a file host that wants the Bearer. dc sends none there, so the file host
    // refuses, the item fails and the run ends; no token ever went to that host, and none is in the failure
    @Test
    @Timeout(120)
    void aFileHostThatWantsTheBearerFailsTheRunAndGetsNoToken() throws Exception {
        ConfluenceSources.files().wantsBearer(true);
        Map<String, String> configuration = Harvest.configuration(testServer, secretsDir, Map.of());
        try (ContentStore contentStore = Harvest.store(configuration)) {
            RuntimeException failure = assertThrows(RuntimeException.class,
                    () -> Harvest.run(Harvest.OAUTH, configuration, contentStore, Map.of(), null));
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                assertFalse(String.valueOf(cause.getMessage()).contains("sim-atlassian-token"), cause.getMessage());
            }
        }
        assertFalse(ConfluenceSources.files().seen().isEmpty());
        assertTrue(ConfluenceSources.files().seen().stream().allMatch(request -> request.authorization() == null && request.status() == 401),
                ConfluenceSources.files().seen().toString());
    }
}
