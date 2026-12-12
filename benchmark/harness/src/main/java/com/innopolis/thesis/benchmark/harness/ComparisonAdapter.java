package com.innopolis.thesis.benchmark.harness;

import java.util.concurrent.CompletableFuture;

public interface ComparisonAdapter extends AutoCloseable {
    CompletableFuture<Void> submit(ComparisonService.Request request);
    @Override void close();
}
