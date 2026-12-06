package com.innopolis.thesis.benchmark.harness;

/**
 * One concurrency model. The meter decides how long to run and how to record
 * metrics. The model decides how a request waits and how workers are scheduled.
 */
public interface ConcurrencyModel extends AutoCloseable {

    String name();

    /**
     * Block until {@code workers} loops have stopped.
     * Each loop handles requests until {@code deadlineNanos}.
     */
    void run(int workers, long deadlineNanos, Workload workload, ResultSink sink) throws InterruptedException;

    @Override
    void close();
}
