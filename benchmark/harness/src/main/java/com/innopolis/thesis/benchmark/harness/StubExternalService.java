package com.innopolis.thesis.benchmark.harness;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * In-process stand-in for an external API: fixed delay and a hard cap
 * on how many calls may run at once.
 */
public final class StubExternalService implements AutoCloseable {

    private final long delayNanos;
    private final int maxConcurrentCalls;
    private final Semaphore concurrencyLimit;
    private final ExecutorService asyncExecutor;
    private final AtomicInteger occupiedSlots = new AtomicInteger();
    private final AtomicInteger peakOccupiedSlots = new AtomicInteger();
    private final AtomicInteger slotsAtCancellation = new AtomicInteger();

    public StubExternalService(long delayNanos, int maxConcurrentCalls) {
        if (maxConcurrentCalls < 1) {
            throw new IllegalArgumentException("external-limit must be >= 1");
        }
        this.delayNanos = delayNanos;
        this.maxConcurrentCalls = maxConcurrentCalls;
        // Fair queue: a call waits its turn. An unfair semaphore lets a thread
        // that just finished barge ahead, which inflates p99 and hides the queue.
        this.concurrencyLimit = new Semaphore(maxConcurrentCalls, true);
        this.asyncExecutor = Executors.newFixedThreadPool(maxConcurrentCalls, task -> {
            Thread thread = new Thread(task, "stub-async-" + System.identityHashCode(task));
            thread.setDaemon(true);
            return thread;
        });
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

    /**
     * Starts one external call and returns a cancellable completion handle.
     * The model thread does not perform the sleep itself; the stub owns these
     * workers so that fan-out can be composed without a pool deadlock.
     */
    public AsyncCall callAsync() {
        CompletableFuture<Long> completion = new CompletableFuture<>();
        Future<?> task = asyncExecutor.submit(() -> {
            try {
                completion.complete(call());
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                completion.completeExceptionally(ex);
            } catch (RuntimeException ex) {
                completion.completeExceptionally(ex);
            }
        });
        return new AsyncCall(completion, task);
    }

    public int slotsAtLastCancellation() {
        return slotsAtCancellation.get();
    }

    public void resetCancellationStats() {
        slotsAtCancellation.set(0);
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

    @Override
    public void close() {
        asyncExecutor.shutdownNow();
    }

    public final class AsyncCall {

        private final CompletableFuture<Long> completion;
        private final Future<?> task;

        private AsyncCall(CompletableFuture<Long> completion, Future<?> task) {
            this.completion = completion;
            this.task = task;
        }

        public CompletableFuture<Long> completion() {
            return completion;
        }

        public boolean cancel() {
            if (task.isDone()) {
                return false;
            }
            slotsAtCancellation.accumulateAndGet(occupiedSlots.get(), Math::max);
            boolean cancelled = task.cancel(true);
            completion.cancel(false);
            return cancelled;
        }
    }
}
