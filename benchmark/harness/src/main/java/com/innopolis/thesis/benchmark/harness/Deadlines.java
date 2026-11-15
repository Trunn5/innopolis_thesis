package com.innopolis.thesis.benchmark.harness;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public final class Deadlines {

    private Deadlines() {
    }

    public static void await(CountDownLatch done, long deadlineNanos) throws InterruptedException {
        long remaining = deadlineNanos - System.nanoTime();
        long timeout = Math.max(0L, remaining) + TimeUnit.SECONDS.toNanos(30);
        if (!done.await(timeout, TimeUnit.NANOSECONDS)) {
            throw new IllegalStateException(
                    "workers did not finish within 30s after the deadline; possible pool deadlock"
            );
        }
    }
}
