package com.innopolis.thesis.benchmark.harness;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StubExternalServiceTest {

    private static final long DELAY_NANOS = Duration.ofMillis(20).toNanos();

    @Test
    void oneCallTakesTheDelayAndDoesNotWait() throws InterruptedException {
        StubExternalService stub = new StubExternalService(DELAY_NANOS, 1);

        long start = System.nanoTime();
        long waited = stub.call();
        long elapsed = System.nanoTime() - start;

        assertTrue(elapsed >= DELAY_NANOS, "call returned before the delay: " + elapsed);
        assertTrue(waited < Duration.ofMillis(5).toNanos(), "free slot, but waited " + waited);
        assertEquals(0, stub.occupiedSlots());
    }

    @Test
    void occupiedSlotsNeverExceedTheLimit() throws InterruptedException {
        int limit = 4;
        int callers = 32;
        StubExternalService stub = new StubExternalService(DELAY_NANOS, limit);
        CountDownLatch done = new CountDownLatch(callers);

        try (ExecutorService executor = Executors.newFixedThreadPool(callers)) {
            for (int i = 0; i < callers; i++) {
                executor.submit(() -> {
                    try {
                        stub.call();
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    } finally {
                        done.countDown();
                    }
                });
            }
            assertTrue(done.await(10, TimeUnit.SECONDS));
        }

        assertEquals(limit, stub.peakOccupiedSlots());
        assertEquals(0, stub.occupiedSlots());
    }

    @Test
    void limitBelowOneIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new StubExternalService(DELAY_NANOS, 0));
    }
}
