package com.innopolis.thesis.benchmark.harness;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;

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
            Thread.ofVirtual().start(() -> worker(executor, deadlineNanos, workload, sink, done));
        }
        Deadlines.await(done, deadlineNanos);
    }

    private static void worker(
            ExecutorService executor,
            long deadlineNanos,
            Workload workload,
            ResultSink sink,
            CountDownLatch done
    ) {
        WorkerBuffer buffer = new WorkerBuffer();
        try {
            while (System.nanoTime() < deadlineNanos) {
                // The driver is the closed-loop load generator. Starting the
                // timer before submit makes executor queueing part of latency.
                long arrivalNanos = System.nanoTime();
                Future<Long> request = executor.submit(
                        () -> BlockingRequest.handle(workload, buffer, arrivalNanos));
                try {
                    long externalWait = request.get();
                    buffer.recordSuccess(System.nanoTime() - arrivalNanos, externalWait);
                } catch (InterruptedException ex) {
                    request.cancel(true);
                    Thread.currentThread().interrupt();
                    buffer.recordFailure();
                    break;
                } catch (ExecutionException ex) {
                    if (ex.getCause() instanceof RequestTimedOutException) {
                        buffer.recordTimeout();
                    } else {
                        buffer.recordFailure();
                    }
                } catch (RuntimeException ex) {
                    buffer.recordFailure();
                }
            }
        } finally {
            buffer.flushTo(sink);
            done.countDown();
        }
    }
}
