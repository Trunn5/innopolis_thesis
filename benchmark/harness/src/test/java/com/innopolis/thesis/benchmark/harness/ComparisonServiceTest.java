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
}
