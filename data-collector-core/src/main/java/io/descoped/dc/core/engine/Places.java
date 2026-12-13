package io.descoped.dc.core.engine;

import io.descoped.dc.api.error.RunFailedException;

import java.util.concurrent.Semaphore;

/**
 * The most items a run works on at once ({@code data.collector.worker.threads}). An item takes a place before it
 * starts and gives it back when it is done; whatever the item calls, to any depth, runs under its place, so a holder of
 * a place never waits for another one, and a run cannot lock itself up, with one place too. Places are taken in the
 * order they are asked for. The places belong to one run: a place taken for an item that never started, because the
 * run was failing, ends with the run.
 */
public final class Places {

    private final Semaphore places;

    public Places(int count) {
        this.places = new Semaphore(count, true);
    }

    /**
     * Waits for a place.
     *
     * @throws RunFailedException when the thread is interrupted while it waits; its interrupt status is kept
     */
    public void take() {
        try {
            places.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RunFailedException(e);
        }
    }

    /**
     * Gives a place back.
     */
    public void give() {
        places.release();
    }
}
