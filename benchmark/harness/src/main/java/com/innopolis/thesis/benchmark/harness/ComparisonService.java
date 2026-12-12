package com.innopolis.thesis.benchmark.harness;

import java.util.ArrayDeque;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** One instance per API contract. Only the timer thread owns the async FIFO. */
public final class ComparisonService implements AutoCloseable {
    private final Semaphore permits;
    private final int limit;
    private final long delay;
    private final AtomicInteger active = new AtomicInteger();
    private final AtomicInteger peak = new AtomicInteger();
    private final ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1,
            Thread.ofPlatform().name("service-timer").factory());
    private final ExecutorService publisher = Executors.newFixedThreadPool(2,
            Thread.ofPlatform().name("service-publish-", 0).factory());
    private final ArrayDeque<Request> waiting = new ArrayDeque<>();

    public ComparisonService(int limit, long delayMs) {
        if (limit < 1 || delayMs < 1) throw new IllegalArgumentException();
        this.limit = limit;
        this.permits = new Semaphore(limit, true);
        this.delay = TimeUnit.MILLISECONDS.toNanos(delayMs);
        timer.setRemoveOnCancelPolicy(true);
    }

    public int active() { return active.get(); }
    public int resetPeak() { return peak.getAndSet(0); }

    public final class Request {
        private final CompletableFuture<Void> result = new CompletableFuture<>();
        private ScheduledFuture<?> alarm;
        public final long ready;
        public long started, submitted, admitted, released, published;
        public String cpuThread, serviceThread, publishThread, completionThread;
        public int checksum;

        public Request(long ready) { this.ready = ready; }

        public void compute() {
            started = System.nanoTime();
            cpuThread = thread();
            checksum = mix(ready);
        }

        private void enter() {
            peak.accumulateAndGet(active.incrementAndGet(), Math::max);
            serviceThread = thread();
            admitted = System.nanoTime();
        }

        private void leave() {
            released = System.nanoTime();
            active.decrementAndGet();
        }

        public void blocking() throws InterruptedException {
            submitted = System.nanoTime();
            permits.acquire();
            try {
                enter();
                TimeUnit.NANOSECONDS.sleep(delay);
            } finally {
                leave();
                permits.release();
                publishThread = thread();
                published = System.nanoTime();
            }
        }

        public CompletableFuture<Void> async() {
            submitted = System.nanoTime();
            timer.execute(() -> {
                waiting.addLast(this);
                admit();
            });
            result.whenComplete((v, error) -> {
                if (result.isCancelled()) timer.execute(() -> {
                    if (waiting.remove(this)) return;
                    if (alarm != null && alarm.cancel(false)) {
                        leave();
                        admit();
                    }
                });
            });
            return result;
        }

        private void finish() {
            alarm = null;
            leave();
            admit();
            publisher.execute(() -> {
                publishThread = thread();
                published = System.nanoTime();
                result.complete(null);
            });
        }
    }

    private void admit() {
        while (active.get() < limit && !waiting.isEmpty()) {
            Request next = waiting.removeFirst();
            if (next.result.isCancelled()) continue;
            next.enter();
            next.alarm = timer.schedule(next::finish, delay, TimeUnit.NANOSECONDS);
        }
    }

    public static int mix(long seed) {
        int value = (int) seed;
        for (int i = 0; i < 100; i++) value = Integer.rotateLeft(value * 31 + i, 7);
        return value;
    }

    private static String thread() {
        return Thread.currentThread().isVirtual() ? "virtual" : Thread.currentThread().getName();
    }

    @Override public void close() {
        timer.close();
        publisher.close();
    }
}
