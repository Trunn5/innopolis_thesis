package com.innopolis.thesis.benchmark.harness;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@Timeout(5)
class ComparisonServiceTest {
    @Test void timerAdvancesFifoDespiteBlockedContinuation() throws Exception {
        try (var service = new ComparisonService(1, 50)) {
            var a = service.new Request(0);
            var b = service.new Request(0);
            var gate = new CountDownLatch(1);
            try {
                var done = a.async().thenRun(() -> {
                    try { gate.await(2, TimeUnit.SECONDS); }
                    catch (InterruptedException e) { throw new AssertionError(e); }
                });
                b.async().get(1, TimeUnit.SECONDS);
                assertFalse(done.isDone());
                assertTrue(b.admitted >= a.released);
                assertTrue(a.publishThread.startsWith("service-publish-"));
                assertEquals(1, service.resetPeak());
            } finally { gate.countDown(); }
        }
    }

    @Test void cancelQueuedAndActiveReleasesSlot() throws Exception {
        try (var service = new ComparisonService(1, 500)) {
            var a = service.new Request(0);
            var b = service.new Request(0);
            var c = service.new Request(0);
            var first = a.async();
            var second = b.async();
            var third = c.async();
            while (service.active() == 0) Thread.sleep(1);
            assertTrue(second.cancel(false));
            assertTrue(first.cancel(false));
            third.get(2, TimeUnit.SECONDS);
            assertTrue(a.released > 0 && a.released <= c.admitted);
            assertEquals(0, b.admitted);
            assertEquals(0, service.active());
        }
    }

    @Test void detailedProbeSeparatesComputationAndTimerQueue() throws Exception {
        try (var service = new ComparisonService(1, 0)) {
            var r = service.new Request(System.nanoTime(), 17, 1000, true);
            r.compute();
            r.async().get(1, TimeUnit.SECONDS);
            assertEquals(ComparisonService.mix(17, 1000), r.checksum);
            assertTrue(r.ready <= r.started && r.started <= r.computed);
            assertTrue(r.computed <= r.submitted && r.submitted <= r.fifo);
            assertTrue(r.fifo <= r.admitted && r.admitted <= r.released);
            assertTrue(r.released <= r.published);
            assertEquals(0, service.active());
        }
    }

    @Test void defaultRequestRetainsOriginalWorkload() {
        try (var service = new ComparisonService(1, 20)) {
            var r = service.new Request(42);
            r.compute();
            assertEquals(ComparisonService.mix(42, 100), r.checksum);
            assertEquals(0, r.computed);
        }
    }
}
