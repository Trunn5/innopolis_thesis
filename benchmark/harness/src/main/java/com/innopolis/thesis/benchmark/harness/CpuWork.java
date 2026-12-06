package com.innopolis.thesis.benchmark.harness;

/**
 * Same CPU loop for every model. The volatile store keeps the JIT from deleting it.
 */
public final class CpuWork {

    private static volatile int sink;

    private CpuWork() {
    }

    public static void run(int iterations) {
        for (int i = 0; i < iterations; i++) {
            int mixed = i * 31 + 17;
            if ((mixed & 0xFF) == 0) {
                sink = mixed;
            }
        }
    }
}
