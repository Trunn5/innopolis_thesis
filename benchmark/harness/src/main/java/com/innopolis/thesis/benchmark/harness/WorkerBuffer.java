package com.innopolis.thesis.benchmark.harness;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Per-worker buffer. The shared collector is touched once, when the worker exits,
 * so the meter lock is not taken on every request.
 */
public final class WorkerBuffer {

    private static final AtomicLong liveCompleted = new AtomicLong();

    private final List<Long> latencies = new ArrayList<>();
    private final List<Long> waits = new ArrayList<>();
    private volatile int cpuSink;
    private long failures;
    private long timedOut;

    public static void resetLiveCompleted() {
        liveCompleted.set(0);
    }

    public static long liveCompleted() {
        return liveCompleted.get();
    }

    public void recordSuccess(long latencyNanos, long externalWaitNanos) {
        latencies.add(latencyNanos);
        waits.add(externalWaitNanos);
        liveCompleted.incrementAndGet();
    }

    public void recordFailure() {
        failures++;
    }

    public void recordTimeout() {
        timedOut++;
    }

    public void consumeCpu(int value) {
        cpuSink = value;
    }

    public void flushTo(ResultSink sink) {
        sink.addWorker(latencies, waits, failures, timedOut);
    }
}
