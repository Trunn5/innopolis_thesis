package com.innopolis.thesis.benchmark.harness;

/**
 * The shared request inputs. Every model reads the same iterations, call count,
 * and stub. The model itself chooses how to schedule that work.
 */
public final class Workload {

    private final int computeIterations;
    private final int externalCallCount;
    private final StubExternalService external;
    private final boolean fanOut;
    private final long timeoutNanos;
    private final String waitMode;

    public Workload(int computeIterations, int externalCallCount, StubExternalService external) {
        this(computeIterations, externalCallCount, external, false, 0L, "blocking");
    }

    public Workload(
            int computeIterations,
            int externalCallCount,
            StubExternalService external,
            boolean fanOut,
            long timeoutNanos
    ) {
        this(computeIterations, externalCallCount, external, fanOut, timeoutNanos, "blocking");
    }

    public Workload(
            int computeIterations,
            int externalCallCount,
            StubExternalService external,
            boolean fanOut,
            long timeoutNanos,
            String waitMode
    ) {
        if (computeIterations < 0) {
            throw new IllegalArgumentException("compute-iterations must be >= 0");
        }
        if (externalCallCount < 0) {
            throw new IllegalArgumentException("external-calls must be >= 0");
        }
        if (timeoutNanos < 0) {
            throw new IllegalArgumentException("timeout must be >= 0");
        }
        if (!waitMode.equals("blocking") && !waitMode.equals("nonblocking") && !waitMode.equals("fanout")) {
            throw new IllegalArgumentException("wait-mode must be blocking, nonblocking, or fanout");
        }
        this.computeIterations = computeIterations;
        this.externalCallCount = externalCallCount;
        this.external = external;
        this.fanOut = fanOut;
        this.timeoutNanos = timeoutNanos;
        this.waitMode = waitMode;
    }

    public int computeIterations() {
        return computeIterations;
    }

    public int externalCallCount() {
        return externalCallCount;
    }

    public StubExternalService external() {
        return external;
    }

    public boolean fanOut() {
        return fanOut;
    }

    public long timeoutNanos() {
        return timeoutNanos;
    }

    public String waitMode() {
        return waitMode;
    }

    public boolean nonBlockingWait() {
        return waitMode.equals("nonblocking");
    }
}
