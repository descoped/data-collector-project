package io.descoped.dc.collectors.brreg.limits;

import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.observer.HostEvent;
import io.descoped.dc.api.observer.LimitWindow;
import io.descoped.dc.api.observer.RequestEvent;
import io.descoped.dc.api.observer.RequestObservation;

import java.time.Instant;

/**
 * The engine observer the tests' module provides, as a deployment adds one: dc finds it among the providers and
 * calls it for every worker of the JVM. It passes what the host limiter decides, and the requests sent, to the record
 * a test follows ({@link #follow(LimitsRecord)}), and to nothing when no test follows one.
 */
public final class LimitsObserver implements EngineObserver {

    private static volatile LimitsRecord followed;

    /**
     * Made by dc, which finds the observer by the module's {@code provides}.
     */
    public LimitsObserver() {
        // what it observes is the record a test follows
    }

    /**
     * Passes what the limiter decides to a record, until it is followed no more.
     *
     * @param record the record, or {@code null} for none
     */
    static void follow(LimitsRecord record) {
        followed = record;
    }

    @Override
    public RequestObservation requestStarted(RequestEvent request) {
        LimitsRecord record = followed;
        return record == null ? RequestObservation.NONE : record.requestStarted(request);
    }

    @Override
    public void limitWindowEnded(HostEvent host, LimitWindow window) {
        LimitsRecord record = followed;
        if (record != null) {
            record.limitWindowEnded(host, window);
        }
    }

    @Override
    public void limitChanged(HostEvent host, int from, int to, String why) {
        LimitsRecord record = followed;
        if (record != null) {
            record.limitChanged(host, from, to, why);
        }
    }

    @Override
    public void hostPaused(HostEvent host, Instant until, String why) {
        LimitsRecord record = followed;
        if (record != null) {
            record.hostPaused(host, until, why);
        }
    }

    @Override
    public void hostBlocked(HostEvent host, String why, boolean last) {
        LimitsRecord record = followed;
        if (record != null) {
            record.hostBlocked(host, why, last);
        }
    }

    @Override
    public void retryRefused(HostEvent host) {
        LimitsRecord record = followed;
        if (record != null) {
            record.retryRefused(host);
        }
    }
}
