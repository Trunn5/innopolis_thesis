package com.innopolis.thesis.benchmark.harness;

/**
 * The shared request inputs. Every model reads the same iterations, call count,
 * and stub. The model itself chooses how to schedule that work.
 */
public final class Workload {

    private final int computeIterations;
    private final int externalCallCount;
    private final StubExternalService external;

    public Workload(int computeIterations, int externalCallCount, StubExternalService external) {
        this.computeIterations = computeIterations;
        this.externalCallCount = externalCallCount;
        this.external = external;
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
}
