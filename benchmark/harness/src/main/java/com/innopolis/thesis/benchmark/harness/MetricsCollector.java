package com.innopolis.thesis.benchmark.harness;

import java.util.ArrayList;
import java.util.List;
import java.util.LongSummaryStatistics;

public final class MetricsCollector implements ResultSink {

    private final List<Long> latenciesNanos = new ArrayList<>();
    private final List<Long> externalWaitNanos = new ArrayList<>();
    private final List<Integer> platformThreadSamples = new ArrayList<>();
    private final List<Integer> occupiedSlotSamples = new ArrayList<>();
    private long completed;
    private long failed;
    private long timedOut;

    @Override
    public synchronized void addWorker(
            List<Long> latencyNanos,
            List<Long> waitNanos,
            long workerFailures,
            long workerTimedOut
    ) {
        latenciesNanos.addAll(latencyNanos);
        externalWaitNanos.addAll(waitNanos);
        completed += latencyNanos.size();
        failed += workerFailures;
        timedOut += workerTimedOut;
    }

    public synchronized void sample(int platformThreads, int occupiedSlots) {
        platformThreadSamples.add(platformThreads);
        occupiedSlotSamples.add(occupiedSlots);
    }

    public synchronized long completed() {
        return completed;
    }

    public synchronized long failed() {
        return failed;
    }

    public synchronized long timedOut() {
        return timedOut;
    }

    public synchronized List<Long> latenciesNanos() {
        return List.copyOf(latenciesNanos);
    }

    public synchronized LongSummaryStatistics latencyStats() {
        LongSummaryStatistics stats = new LongSummaryStatistics();
        for (long value : latenciesNanos) {
            stats.accept(value);
        }
        return stats;
    }

    public synchronized double avgExternalWaitNanos() {
        return averageLong(externalWaitNanos);
    }

    public synchronized double avgPlatformThreads() {
        return averageInt(platformThreadSamples);
    }

    public synchronized int maxPlatformThreads() {
        return maxInt(platformThreadSamples);
    }

    public synchronized double avgOccupiedSlots() {
        return averageInt(occupiedSlotSamples);
    }

    public synchronized int maxOccupiedSlotSamples() {
        return maxInt(occupiedSlotSamples);
    }

    public synchronized void reset() {
        latenciesNanos.clear();
        externalWaitNanos.clear();
        platformThreadSamples.clear();
        occupiedSlotSamples.clear();
        completed = 0;
        failed = 0;
        timedOut = 0;
    }

    private static double averageLong(List<Long> values) {
        if (values.isEmpty()) {
            return 0;
        }
        long sum = 0;
        for (long value : values) {
            sum += value;
        }
        return sum / (double) values.size();
    }

    private static double averageInt(List<Integer> values) {
        if (values.isEmpty()) {
            return 0;
        }
        long sum = 0;
        for (int value : values) {
            sum += value;
        }
        return sum / (double) values.size();
    }

    private static int maxInt(List<Integer> values) {
        int max = 0;
        for (int value : values) {
            if (value > max) {
                max = value;
            }
        }
        return max;
    }
}
