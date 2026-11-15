package com.innopolis.thesis.benchmark.harness;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * In-process stand-in for an external API: fixed delay and a hard cap
 * on how many calls may run at once.
 */
public final class StubExternalService {

    private final long delayNanos;
    private final int maxConcurrentCalls;
    private final Semaphore concurrencyLimit;
    private final AtomicInteger occupiedSlots = new AtomicInteger();
    private final AtomicInteger peakOccupiedSlots = new AtomicInteger();

    public StubExternalService(long delayNanos, int maxConcurrentCalls) {
        if (maxConcurrentCalls < 1) {
            throw new IllegalArgumentException("external-limit must be >= 1");
        }
        this.delayNanos = delayNanos;
        this.maxConcurrentCalls = maxConcurrentCalls;
        // Fair queue: a call waits its turn. An unfair semaphore lets a thread
        // that just finished barge ahead, which inflates p99 and hides the queue.
        this.concurrencyLimit = new Semaphore(maxConcurrentCalls, true);
    }

    /**
     * @return nanoseconds spent waiting for a free slot, before the delay itself
     */
    public long call() throws InterruptedException {
        long waitStart = System.nanoTime();
        concurrencyLimit.acquire();
        long waitedNanos = System.nanoTime() - waitStart;
        int occupied = occupiedSlots.incrementAndGet();
        peakOccupiedSlots.accumulateAndGet(occupied, Math::max);
        try {
            if (delayNanos > 0) {
                TimeUnit.NANOSECONDS.sleep(delayNanos);
            }
            return waitedNanos;
        } finally {
            occupiedSlots.decrementAndGet();
            concurrencyLimit.release();
        }
    }

    public int occupiedSlots() {
        return occupiedSlots.get();
    }

    public int peakOccupiedSlots() {
        return peakOccupiedSlots.get();
    }

    public void resetPeakOccupiedSlots() {
        peakOccupiedSlots.set(occupiedSlots.get());
    }

    public int maxConcurrentCalls() {
        return maxConcurrentCalls;
    }
}
