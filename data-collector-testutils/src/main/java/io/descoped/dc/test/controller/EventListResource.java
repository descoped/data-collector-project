package io.descoped.dc.test.controller;

import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;

class EventListResource extends AbstractResource {

    private static final Logger LOG = LoggerFactory.getLogger(EventListResource.class);

    static Map<String, AtomicInteger> urlRetryMap = new ConcurrentHashMap<>();

    EventListResource() {
    }

    @Override
    void handle(HttpServerExchange exchange) {
        boolean gzip = getQueryParam(exchange.getQueryParameters(), "gzip", false);
        int position = getQueryParam(exchange.getQueryParameters(), "position", 1);
        int pageSize = getQueryParam(exchange.getQueryParameters(), "pageSize", 50);
        int stopAt = getQueryParam(exchange.getQueryParameters(), "stopAt", 25);
        int retries = getQueryParam(exchange.getQueryParameters(), "retries", -1);

        // schedule resource availability after given number of retries
        int lastRetryCount;
        if (retries > -1 && (lastRetryCount = urlRetryMap.computeIfAbsent(exchange.getRequestURL() + "?" + exchange.getQueryString(), counter -> new AtomicInteger(retries)).decrementAndGet()) >= 0) {
            LOG.trace("lastRetryCount: {}, {}", lastRetryCount, exchange.getRequestURL() + "?" + exchange.getQueryString());
            if (lastRetryCount == 0) {
                urlRetryMap.remove(exchange.getRequestURL() + "?" + exchange.getQueryString());
            } else {
                exchange.setStatusCode(404);
                exchange.getResponseSender().send("");
                return;
            }
        }


        Optional<String> contentTypeHeader = getContentTypeHeader(exchange);
        String contentType = contentTypeHeader.orElse(APPLICATION_JSON);

        if (APPLICATION_JSON.equals(contentType)) {
            String payload = renderEventListAsJson(position, pageSize, stopAt);
            exchange.setStatusCode(200);
            exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, APPLICATION_JSON);
            if (gzip) {
                exchange.getResponseSender().send(ByteBuffer.wrap(gzip(payload.getBytes())));
            } else {
                exchange.getResponseSender().send(payload);
            }
            return;

        } else if (APPLICATION_XML.equals(contentType)) {
            String linkNextURL = String.format("http://%s:%s%s?position=%s&pageSize=%s%s", exchange.getHostName(), exchange.getHostPort(),
                    exchange.getRequestPath(), position + pageSize, pageSize, stopAt == -1 ? "" : "&stopAt=" + stopAt
            );

            String payload = renderEventListAsXml(position, pageSize, stopAt, linkNextURL);
            exchange.setStatusCode(200);
            exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, APPLICATION_XML);
            if (gzip) {
                exchange.getResponseSender().send(ByteBuffer.wrap(gzip(payload.getBytes())));
            } else {
                exchange.getResponseSender().send(payload);
            }
            return;
        }

        exchange.setStatusCode(404);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "text/plain");
        exchange.getResponseSender().send("Not found: " + exchange.getRequestPath());
    }

    Map<String, Object> getListDataModel(int fromPosition, int pageSize, int stopAt) {
        Map<String, Object> dataModel = new HashMap<>();
        List<EventListItem> list = new ArrayList<>();
        if (stopAt == -1 || fromPosition < stopAt) {
            for (int n = fromPosition; n < fromPosition + pageSize; n++) {
                list.add(new EventListItem(n, n + EventItem.EVENT_ID_OFFSET));
            }
        }
        dataModel.put("list", list);
        return dataModel;
    }

    String renderEventListAsXml(int fromPosition, int pageSize, int stopAt, String linkNextURL) {
        Map<String, Object> listDataModel = getListDataModel(fromPosition, pageSize, stopAt);
        listDataModel.put("linkNextURL", linkNextURL);
        StringWriter output = renderTemplate("event-list-xml.ftl", listDataModel);
        return compactXml(output.toString());
    }

    String renderEventListAsJson(int fromPosition, int pageSize, int stopAt) {
        StringWriter output = renderTemplate("event-list-json.ftl", getListDataModel(fromPosition, pageSize, stopAt));
        String json = output.toString();
        return compactJson(json);
    }


    // the bytes gzip compressed
    static byte[] gzip(byte[] data) {
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(compressed)) {
            gzip.write(data);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return compressed.toByteArray();
    }
}
