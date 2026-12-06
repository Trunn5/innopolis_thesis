package com.innopolis.thesis.benchmark.harness;

import java.util.List;

/**
 * A worker flushes its local buffer here once, when the loop exits.
 */
public interface ResultSink {

    void addWorker(List<Long> latencyNanos, List<Long> waitNanos, long failures, long timedOut);
}
