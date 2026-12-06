package com.innopolis.thesis.benchmark.harness;

/** Same CPU loop for every model, with a sink owned by the current worker. */
public final class CpuWork {

    private CpuWork() {
    }

    public static void run(int iterations, WorkerBuffer sink) {
        for (int i = 0; i < iterations; i++) {
            int mixed = i * 31 + 17;
            if ((mixed & 0xFF) == 0) {
                sink.consumeCpu(mixed);
            }
        }
    }
}
