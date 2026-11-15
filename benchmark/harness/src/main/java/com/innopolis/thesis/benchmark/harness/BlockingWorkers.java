package com.innopolis.thesis.benchmark.harness;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

/** Closed loop used by the two Java models. Scheduling differs only by the executor. */
public final class BlockingWorkers {

    private BlockingWorkers() {
    }

    public static void run(
            ExecutorService executor,
            int workers,
            long deadlineNanos,
            Workload workload,
            ResultSink sink
    ) throws InterruptedException {
        CountDownLatch done = new CountDownLatch(workers);
        for (int i = 0; i < workers; i++) {
            executor.submit(() -> worker(deadlineNanos, workload, sink, done));
        }
        Deadlines.await(done, deadlineNanos);
    }

    private static void worker(long deadlineNanos, Workload workload, ResultSink sink, CountDownLatch done) {
        WorkerBuffer buffer = new WorkerBuffer();
        try {
            while (System.nanoTime() < deadlineNanos) {
                long start = System.nanoTime();
                try {
                    long externalWait = BlockingRequest.handle(workload);
                    buffer.recordSuccess(System.nanoTime() - start, externalWait);
                } catch (Exception ex) {
                    buffer.recordFailure();
                }
            }
        } finally {
            buffer.flushTo(sink);
            done.countDown();
        }
    }
}
