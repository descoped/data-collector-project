package io.descoped.dc.core.health;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.api.content.HealthContentStreamMonitor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * The content stream section of a worker's health, as the server renders it: every name, its order, and what is left
 * out when it has no value. The names are core's; the content store's monitor gives plain values.
 */
class ContentStreamHealthPinTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    static HealthContentStreamMonitor monitor() {
        HealthContentStreamMonitor monitor = new HealthContentStreamMonitor(() -> false, () -> 3, () -> 4);
        monitor.incrementPaginationDocumentCount();
        monitor.incrementPaginationDocumentCount();
        monitor.addPaginationDocumentSize(300);
        monitor.updateLastPaginationDocumentWriteDuration(10);
        monitor.updateLastPaginationDocumentWriteDuration(20);
        monitor.incrementEntryBufferCount();
        monitor.addEntryBufferSize(70);
        monitor.updateLastEntryBufferWriteDuration(5);
        monitor.incrementDocumentBufferCount();
        monitor.addDocumentBufferSize(90);
        monitor.updateLastDocumentBufferWriteDuration(6);
        monitor.addPublishedBufferCount(8);
        monitor.updateLastPublishedBufferCount(2);
        monitor.addPublishedPositionCount(5);
        monitor.updateLastPublishedPositionWriteDuration(7);
        return monitor;
    }

    static String rendered(HealthContentStreamMonitor monitor) throws Exception {
        return JSON.writeValueAsString(new HealthWorkerMonitor.ContentStoreInfo("topic", "1", "5", monitor.build()));
    }

    @Test
    void thatTheSectionHasEveryNameInItsOrderAndNoLastSeenBeforeAPublish() throws Exception {
        assertEquals("{\"topic\":\"topic\",\"start-position\":\"1\",\"last-position\":\"5\","
                + "\"page-document-count\":2,\"avg-page-document-size-bytes\":150,"
                + "\"last-page-document-write-duration-millis\":20,\"avg-page-document-write-duration-millis\":15,"
                + "\"page-entry-count\":1,\"avg-page-entry-size-bytes\":70,"
                + "\"last-page-entry-write-duration-millis\":5,\"avg-page-entry-write-duration-millis\":5,"
                + "\"entry-document-count\":1,\"avg-entry-document-size-bytes\":90,"
                + "\"last-entry-document-write-duration-millis\":6,\"avg-entry-document-write-duration-millis\":6,"
                + "\"active-position-count\":3,\"active-buffer-count\":4,\"published-buffer-count\":8,"
                + "\"last-published-buffer-count\":2,\"published-position-count\":5,"
                + "\"last-published-position-write-duration-millis\":7,"
                + "\"avg-published-position-write-duration-millis\":7}", rendered(monitor()));
    }

    @Test
    void thatLastSeenComesFirstOnceSomethingIsPublished() throws Exception {
        HealthContentStreamMonitor monitor = monitor();
        monitor.updateLastSeen();

        String rendered = rendered(monitor).replaceFirst("\"last-seen\":\"[^\"]+\"", "\"last-seen\":\"*\"");

        assertEquals("{\"topic\":\"topic\",\"start-position\":\"1\",\"last-position\":\"5\",\"last-seen\":\"*\","
                + "\"page-document-count\":2", rendered.substring(0, rendered.indexOf(",\"avg-page-document-size-bytes\"")));
    }

    @Test
    void thatASnapshotBeforeTheRunHasNoContentStreamPart() throws Exception {
        assertEquals("{\"topic\":null,\"start-position\":null,\"last-position\":null}",
                JSON.writeValueAsString(new HealthWorkerMonitor.ContentStoreInfo(null, null, null, null)));
    }
}
