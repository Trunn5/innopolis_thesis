package com.innopolis.thesis.benchmark.harness;

/**
 * Blocking body shared by platform threads and virtual threads.
 * Other models write their own composition and call {@link CpuWork} plus the stub.
 */
public final class BlockingRequest {

    private BlockingRequest() {
    }

    public static long handle(Workload workload) throws InterruptedException {
        CpuWork.run(workload.computeIterations());
        long externalWait = 0;
        for (int i = 0; i < workload.externalCallCount(); i++) {
            externalWait += workload.external().call();
        }
        return externalWait;
    }
}
