package io.descoped.dc.core;

import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.source.EventFeed;
import io.descoped.dc.testkit.Message;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.testkit.simulator.SourceHost;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The event feed of dc's tests (EventFeed), read by a run of a text (EngineCase) as other tests read it: a page of ten
 * XML entries, each with the event id of its event document, which the feed serves too.
 */
@ExtendWith(TestServerExtension.class)
class MockDataTest {

    @Inject
    TestServer server;

    @Test
    @Timeout(120)
    void thatAcceptXmlContent() throws Exception {
        try (SourceHost feed = EventFeed.serve(); EngineCase engineCase = EngineCase.of(server)) {
            engineCase.settings().header("Accept", "application/xml");
            assertEquals(RunStatus.COMPLETED, engineCase.run("""
                    specification MOCK "the mock feed" {
                      uses api 1, jq 1, xpath 1, regex 1
                      topic "mock"

                      get page "%s" {
                        items xpath '/feed/entry' key xpath '/entry/id' {
                          store entry
                          call event(eventId = xpath '/entry/event-id')
                        }
                      }

                      get event(eventId) "%s/${eventId}?type=event" {
                        store event
                      }
                    }
                    """.formatted(EventFeed.url(feed, "/api/events?position=1&pageSize=10"), EventFeed.url(feed, "/api/events"))).status());

            List<Message> messages = engineCase.messages("mock");
            assertEquals(IntStream.rangeClosed(1, 10).mapToObj(String::valueOf).toList(),
                    messages.stream().map(Message::position).toList());
            for (Message message : messages) {
                String entry = message.text("entry");
                String eventId = entry.substring(entry.indexOf("<event-id>") + "<event-id>".length(), entry.indexOf("</event-id>"));
                assertTrue(message.text("event").contains(eventId), () -> "the event document of " + entry + ": " + message.text("event"));
            }
        }
    }
}
