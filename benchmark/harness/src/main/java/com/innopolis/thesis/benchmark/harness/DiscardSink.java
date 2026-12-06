package com.innopolis.thesis.benchmark.harness;

import java.util.List;

/** Warm-up uses this sink so those requests stay out of the CSV. */
public final class DiscardSink implements ResultSink {

    public static final DiscardSink INSTANCE = new DiscardSink();

    private DiscardSink() {
    }

    @Override
    public void addWorker(List<Long> latencyNanos, List<Long> waitNanos, long failures, long timedOut) {
    }
}
