package com.innopolis.thesis.benchmark.platform;

import com.innopolis.thesis.benchmark.harness.BlockingWorkers;
import com.innopolis.thesis.benchmark.harness.ConcurrencyModel;
import com.innopolis.thesis.benchmark.harness.ResultSink;
import com.innopolis.thesis.benchmark.harness.Workload;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

public final class PlatformModel implements ConcurrencyModel {

    private final ExecutorService executor;

    public PlatformModel(int poolSize) {
        if (poolSize < 1) {
            throw new IllegalArgumentException("pool-size must be >= 1");
        }
        AtomicInteger threadId = new AtomicInteger();
        ThreadFactory factory = task -> {
            Thread thread = new Thread(task, "platform-worker-" + threadId.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        this.executor = Executors.newFixedThreadPool(poolSize, factory);
    }

    @Override
    public String name() {
        return "platform-threads";
    }

    @Override
    public void run(int workers, long deadlineNanos, Workload workload, ResultSink sink) throws InterruptedException {
        BlockingWorkers.run(executor, workers, deadlineNanos, workload, sink);
    }

    @Override
    public void close() {
        executor.shutdown();
    }
}
