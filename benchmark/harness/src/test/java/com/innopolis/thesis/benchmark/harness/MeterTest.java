package com.innopolis.thesis.benchmark.harness;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the meter with a trivial thread-per-worker model and checks the numbers
 * against Little's law: with delay D, throughput is min(workers, limit) / D.
 */
class MeterTest {

    private static final int DELAY_MS = 20;
    private static final Duration DURATION = Duration.ofSeconds(1);

    @Test
    void stubBoundRunIsCappedByTheLimit() throws Exception {
        Meter.RunResult result = run(8, 4, null);

        assertEquals(0, result.failed());
        assertEquals(4, result.maxOccupiedSlots());
        assertThroughputNear(result, 4.0 * 1000 / DELAY_MS);
        assertTrue(result.p50LatencyNanos() >= Duration.ofMillis(DELAY_MS).toNanos());
        assertTrue(result.avgExternalWaitNanos() > 0, "callers above the limit must queue");
    }

    @Test
    void workerBoundRunIsCappedByTheWorkers() throws Exception {
        Meter.RunResult result = run(2, 16, null);

        assertEquals(0, result.failed());
        assertEquals(2, result.maxOccupiedSlots());
        assertThroughputNear(result, 2.0 * 1000 / DELAY_MS);
    }

    @Test
    void latencyIncludesExecutorQueueing() throws Exception {
        StubExternalService stub = new StubExternalService(Duration.ofMillis(DELAY_MS).toNanos(), 16);
        Workload workload = new Workload(100, 1, stub);
        Meter.RunConfig config = new Meter.RunConfig(
                "queue", 1, 16, DELAY_MS, 4, DURATION, null, Duration.ZERO);

        try (ConcurrencyModel model = new FixedPoolModel(1)) {
            Meter.RunResult result = new Meter(stub).measure(model, config, workload, null);
            assertTrue(result.p99LatencyNanos() > Duration.ofMillis(DELAY_MS + 5).toNanos(),
                    "p99 should include time spent waiting in the executor queue");
        }
    }

    @Test
    void fanoutRunsCallsInParallel() throws Exception {
        StubExternalService stub = new StubExternalService(Duration.ofMillis(DELAY_MS).toNanos(), 16);
        Workload workload = new Workload(100, 4, stub, true, 0L);
        Meter.RunConfig config = new Meter.RunConfig(
                "fanout", 4, 16, DELAY_MS, 4, true, 0, 1,
                Duration.ofSeconds(1), null, Duration.ZERO);

        try (ConcurrencyModel model = new FixedPoolModel(4)) {
            Meter.RunResult result = new Meter(stub).measure(model, config, workload, null);
            assertEquals(0, result.failed());
            assertEquals(0, result.timedOut());
            assertTrue(result.p50LatencyNanos() >= Duration.ofMillis(DELAY_MS).toNanos());
            assertTrue(result.p50LatencyNanos() < Duration.ofMillis(DELAY_MS * 2L).toNanos(),
                    "fan-out should not serialize four calls");
        } finally {
            stub.close();
        }
    }

    @Test
    void timeoutIsCountedAndCancelledCallsReleaseSlots() throws Exception {
        StubExternalService stub = new StubExternalService(Duration.ofMillis(50).toNanos(), 4);
        Workload workload = new Workload(100, 4, stub, true, Duration.ofMillis(10).toNanos());
        Meter.RunConfig config = new Meter.RunConfig(
                "cancel", 4, 4, 50, 4, true, 10, 4,
                Duration.ofMillis(250), null, Duration.ZERO);

        try (ConcurrencyModel model = new FixedPoolModel(4)) {
            Meter.RunResult result = new Meter(stub).measure(model, config, workload, null);
            assertEquals(0, result.completed());
            assertEquals(0, result.failed());
            assertTrue(result.timedOut() > 0);
            assertTrue(result.slotsAfterCancel() <= 4);

            long waitUntil = System.nanoTime() + Duration.ofSeconds(1).toNanos();
            while (stub.occupiedSlots() != 0 && System.nanoTime() < waitUntil) {
                Thread.sleep(5);
            }
            assertEquals(0, stub.occupiedSlots(), "cancelled calls must release stub slots");
        } finally {
            stub.close();
        }
    }

    @Test
    void csvGetsHeaderOnceAndOneRowPerRun(@TempDir Path dir) throws Exception {
        Path csv = dir.resolve("out.csv");
        run(2, 2, csv);
        run(2, 2, csv);

        List<String> lines = Files.readAllLines(csv);
        assertEquals(3, lines.size());
        assertEquals(Meter.RunResult.csvHeader(), lines.get(0));
    }

    private static Meter.RunResult run(int workers, int limit, Path csv) throws InterruptedException, IOException {
        StubExternalService stub = new StubExternalService(Duration.ofMillis(DELAY_MS).toNanos(), limit);
        Workload workload = new Workload(100, 1, stub);
        Meter.RunConfig config = new Meter.RunConfig(
                "test", workers, limit, DELAY_MS, workers, DURATION, csv, Duration.ZERO);
        try (ConcurrencyModel model = new ThreadPerWorkerModel()) {
            return new Meter(stub).measure(model, config, workload, null);
        }
    }

    private static void assertThroughputNear(Meter.RunResult result, double expectedRps) {
        double rps = result.throughputRps();
        // sleep overshoots, so measured throughput sits a little below the bound
        assertTrue(rps > expectedRps * 0.7 && rps <= expectedRps * 1.05,
                "throughput " + rps + " rps, expected about " + expectedRps);
    }

    /** One platform thread per worker, one stub call per request. */
    private static final class ThreadPerWorkerModel implements ConcurrencyModel {

        @Override
        public String name() {
            return "test-threads";
        }

        @Override
        public void run(int workers, long deadlineNanos, Workload workload, ResultSink sink)
                throws InterruptedException {
            Thread[] threads = new Thread[workers];
            for (int i = 0; i < workers; i++) {
                threads[i] = Thread.ofPlatform().start(() -> loop(deadlineNanos, workload, sink));
            }
            for (Thread thread : threads) {
                thread.join();
            }
        }

        private static void loop(long deadlineNanos, Workload workload, ResultSink sink) {
            WorkerBuffer buffer = new WorkerBuffer();
            while (System.nanoTime() < deadlineNanos) {
                long start = System.nanoTime();
                try {
                    CpuWork.run(workload.computeIterations(), buffer);
                    long waited = workload.external().call();
                    buffer.recordSuccess(System.nanoTime() - start, waited);
                } catch (InterruptedException ex) {
                    buffer.recordFailure();
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            buffer.flushTo(sink);
        }

        @Override
        public void close() {
        }
    }

    private static final class FixedPoolModel implements ConcurrencyModel {

        private final ExecutorService executor;

        private FixedPoolModel(int poolSize) {
            this.executor = Executors.newFixedThreadPool(poolSize);
        }

        @Override
        public String name() {
            return "fixed-pool-test";
        }

        @Override
        public void run(int workers, long deadlineNanos, Workload workload, ResultSink sink)
                throws InterruptedException {
            BlockingWorkers.run(executor, workers, deadlineNanos, workload, sink);
        }

        @Override
        public void close() {
            executor.shutdownNow();
        }
    }
}
