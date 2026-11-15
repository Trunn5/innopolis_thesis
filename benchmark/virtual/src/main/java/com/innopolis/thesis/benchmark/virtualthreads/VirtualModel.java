package com.innopolis.thesis.benchmark.virtualthreads;

import com.innopolis.thesis.benchmark.harness.BlockingWorkers;
import com.innopolis.thesis.benchmark.harness.ConcurrencyModel;
import com.innopolis.thesis.benchmark.harness.ResultSink;
import com.innopolis.thesis.benchmark.harness.Workload;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class VirtualModel implements ConcurrencyModel {

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    @Override
    public String name() {
        return "virtual-threads";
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
