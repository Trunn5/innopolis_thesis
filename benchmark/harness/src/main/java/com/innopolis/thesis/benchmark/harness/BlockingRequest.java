package com.innopolis.thesis.benchmark.harness;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Blocking body shared by platform threads and virtual threads.
 * Other models write their own composition and call {@link CpuWork} plus the stub.
 */
public final class BlockingRequest {

    private BlockingRequest() {
    }

    public static long handle(Workload workload, WorkerBuffer sink)
            throws InterruptedException, RequestTimedOutException {
        return handle(workload, sink, System.nanoTime());
    }

    public static long handle(Workload workload, WorkerBuffer sink, long arrivalNanos)
            throws InterruptedException, RequestTimedOutException {
        CpuWork.run(workload.computeIterations(), sink);
        if (workload.fanOut()) {
            return fanOut(workload, arrivalNanos);
        }
        if (workload.nonBlockingWait()) {
            return asyncSequential(workload, arrivalNanos);
        }
        long externalWait = 0;
        for (int i = 0; i < workload.externalCallCount(); i++) {
            externalWait += workload.external().call();
        }
        return externalWait;
    }

    private static long asyncSequential(Workload workload, long arrivalNanos)
            throws InterruptedException, RequestTimedOutException {
        long totalWait = 0;
        for (int i = 0; i < workload.externalCallCount(); i++) {
            StubExternalService.AsyncCall call = workload.external().callAsync();
            try {
                long remaining = remainingNanos(workload, arrivalNanos);
                if (remaining == 0) {
                    call.cancel();
                    throw new RequestTimedOutException();
                }
                totalWait += call.completion().get(remaining, TimeUnit.NANOSECONDS);
            } catch (TimeoutException ex) {
                call.cancel();
                throw new RequestTimedOutException();
            } catch (ExecutionException ex) {
                call.cancel();
                throw new IllegalStateException("external call failed", ex.getCause());
            } catch (InterruptedException ex) {
                call.cancel();
                throw ex;
            }
        }
        return totalWait;
    }

    private static long fanOut(Workload workload, long arrivalNanos)
            throws InterruptedException, RequestTimedOutException {
        List<StubExternalService.AsyncCall> calls = new ArrayList<>(workload.externalCallCount());
        for (int i = 0; i < workload.externalCallCount(); i++) {
            calls.add(workload.external().callAsync());
        }

        long totalWait = 0;
        try {
            for (StubExternalService.AsyncCall call : calls) {
                long remaining = remainingNanos(workload, arrivalNanos);
                if (remaining == 0) {
                    throw new TimeoutException();
                }
                totalWait += call.completion().get(remaining, TimeUnit.NANOSECONDS);
            }
            return totalWait;
        } catch (TimeoutException ex) {
            cancelAll(calls);
            throw new RequestTimedOutException();
        } catch (ExecutionException ex) {
            cancelAll(calls);
            Throwable cause = ex.getCause();
            if (cause instanceof InterruptedException interrupted) {
                throw interrupted;
            }
            throw new IllegalStateException("external call failed", cause);
        } catch (InterruptedException ex) {
            cancelAll(calls);
            throw ex;
        }
    }

    private static long remainingNanos(Workload workload, long arrivalNanos) {
        if (workload.timeoutNanos() == 0) {
            return Long.MAX_VALUE;
        }
        long deadline = arrivalNanos + workload.timeoutNanos();
        long remaining = deadline - System.nanoTime();
        return Math.max(0L, remaining);
    }

    private static void cancelAll(List<StubExternalService.AsyncCall> calls) {
        for (StubExternalService.AsyncCall call : calls) {
            call.cancel();
        }
    }
}
