package com.innopolis.thesis.benchmark.harness;

import java.io.IOException;
import java.io.PrintWriter;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.LongSummaryStatistics;
import java.util.Locale;

/**
 * Warm-up, sampling, and CSV. The model runs the requests.
 * Thread samples come from {@link ThreadMXBean}, which counts platform threads
 * and does not count virtual threads.
 */
public final class Meter {

    private static final long SAMPLE_INTERVAL_MS = 100;

    private final StubExternalService externalService;
    private final MetricsCollector metrics = new MetricsCollector();
    private volatile boolean sampling;
    private volatile LiveStatus liveStatus = LiveStatus.disabled();

    public Meter(StubExternalService externalService) {
        this.externalService = externalService;
    }

    public RunResult measure(ConcurrencyModel model, RunConfig config, Workload workload, LiveStatus live)
            throws InterruptedException, IOException {
        this.liveStatus = live == null ? LiveStatus.disabled() : live;
        this.liveStatus.begin(model.name(), config.scenario());
        Thread sampler = startSampler();
        RunResult result = null;
        Exception failure = null;
        try {
            if (config.warmup().isPositive()) {
                long warmupDeadline = System.nanoTime() + config.warmup().toNanos();
                model.run(config.inFlight(), warmupDeadline, workload, DiscardSink.INSTANCE);
            }

            metrics.reset();
            externalService.resetPeakOccupiedSlots();
            WorkerBuffer.resetLiveCompleted();
            liveStatus.phase("running");
            long measuredStart = System.nanoTime();
            long deadline = measuredStart + config.duration().toNanos();
            model.run(config.inFlight(), deadline, workload, metrics);
            long elapsedNanos = System.nanoTime() - measuredStart;

            result = summarize(model.name(), config, elapsedNanos);
            if (config.csvOutput() != null) {
                writeCsv(config.csvOutput(), result);
            }
        } catch (InterruptedException | IOException | RuntimeException ex) {
            failure = ex;
        } finally {
            stopSampler(sampler);
        }
        if (failure instanceof InterruptedException interrupted) {
            liveStatus.fail(message(failure));
            throw interrupted;
        }
        if (failure instanceof IOException io) {
            liveStatus.fail(message(failure));
            throw io;
        }
        if (failure instanceof RuntimeException runtime) {
            liveStatus.fail(message(failure));
            throw runtime;
        }
        liveStatus.finish(result);
        return result;
    }

    private static String message(Exception failure) {
        return failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
    }

    private Thread startSampler() {
        sampling = true;
        Thread sampler = Thread.ofPlatform().daemon(true).name("metrics-sampler").unstarted(this::sampleLoop);
        sampler.start();
        return sampler;
    }

    private void sampleLoop() {
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        while (sampling) {
            int threadCount = threads.getThreadCount();
            int occupied = externalService.occupiedSlots();
            metrics.sample(threadCount, occupied);
            liveStatus.observe(WorkerBuffer.liveCompleted(), threadCount, occupied);
            try {
                Thread.sleep(SAMPLE_INTERVAL_MS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private void stopSampler(Thread sampler) throws InterruptedException {
        sampling = false;
        sampler.interrupt();
        sampler.join(1_000);
    }

    private RunResult summarize(String modelName, RunConfig config, long elapsedNanos) {
        List<Long> sorted = new ArrayList<>(metrics.latenciesNanos());
        sorted.sort(Comparator.naturalOrder());
        LongSummaryStatistics stats = metrics.latencyStats();
        int maxOccupied = Math.max(metrics.maxOccupiedSlotSamples(), externalService.peakOccupiedSlots());

        return new RunResult(
                modelName,
                config.scenario(),
                config.poolSize(),
                config.inFlight(),
                config.externalLimit(),
                config.externalDelayMs(),
                config.duration(),
                metrics.completed(),
                metrics.failed(),
                elapsedNanos,
                percentile(sorted, 50),
                percentile(sorted, 95),
                percentile(sorted, 99),
                stats.getAverage(),
                metrics.avgPlatformThreads(),
                metrics.maxPlatformThreads(),
                metrics.avgOccupiedSlots(),
                maxOccupied,
                metrics.avgExternalWaitNanos()
        );
    }

    private static long percentile(List<Long> sorted, int percentile) {
        if (sorted.isEmpty()) {
            return 0L;
        }
        int index = Math.min(sorted.size() - 1, (int) Math.ceil(percentile / 100.0 * sorted.size()) - 1);
        return sorted.get(Math.max(0, index));
    }

    private static void writeCsv(Path path, RunResult result) throws IOException {
        Path parent = path.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        boolean writeHeader = !Files.exists(path) || Files.size(path) == 0;
        try (PrintWriter writer = new PrintWriter(Files.newBufferedWriter(
                path,
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.APPEND
        ))) {
            if (writeHeader) {
                writer.println(RunResult.csvHeader());
            }
            writer.println(result.toCsvRow());
        }
    }

    public record RunConfig(
            String scenario,
            int poolSize,
            int externalLimit,
            int externalDelayMs,
            int inFlight,
            Duration duration,
            Path csvOutput,
            Duration warmup
    ) {
    }

    public record RunResult(
            String model,
            String scenario,
            int poolSize,
            int inFlight,
            int externalLimit,
            int externalDelayMs,
            Duration duration,
            long completed,
            long failed,
            long elapsedNanos,
            long p50LatencyNanos,
            long p95LatencyNanos,
            long p99LatencyNanos,
            double avgLatencyNanos,
            double avgPlatformThreads,
            int maxPlatformThreads,
            double avgOccupiedSlots,
            int maxOccupiedSlots,
            double avgExternalWaitNanos
    ) {
        public double throughputRps() {
            double seconds = elapsedNanos / 1_000_000_000.0;
            return seconds == 0 ? 0 : completed / seconds;
        }

        public static String csvHeader() {
            return "model,scenario,pool_size,in_flight,external_limit,external_delay_ms,duration_sec,"
                    + "completed,failed,throughput_rps,p50_ms,p95_ms,p99_ms,avg_ms,"
                    + "avg_platform_threads,max_platform_threads,avg_occupied_slots,max_occupied_slots,"
                    + "avg_external_wait_ms";
        }

        public String toCsvRow() {
            return String.join(
                    ",",
                    model,
                    scenario,
                    Integer.toString(poolSize),
                    Integer.toString(inFlight),
                    Integer.toString(externalLimit),
                    Integer.toString(externalDelayMs),
                    String.format(Locale.ROOT, "%.1f", duration.toMillis() / 1000.0),
                    Long.toString(completed),
                    Long.toString(failed),
                    String.format(Locale.ROOT, "%.2f", throughputRps()),
                    ms(p50LatencyNanos),
                    ms(p95LatencyNanos),
                    ms(p99LatencyNanos),
                    ms(avgLatencyNanos),
                    String.format(Locale.ROOT, "%.1f", avgPlatformThreads),
                    Integer.toString(maxPlatformThreads),
                    String.format(Locale.ROOT, "%.1f", avgOccupiedSlots),
                    Integer.toString(maxOccupiedSlots),
                    ms(avgExternalWaitNanos)
            );
        }

        private static String ms(double nanos) {
            return String.format(Locale.ROOT, "%.2f", nanos / 1_000_000.0);
        }

        @Override
        public String toString() {
            return String.format(
                    Locale.ROOT,
                    "%s scenario=%s completed=%d failed=%d throughput=%.2f rps "
                            + "p50=%.2fms p99=%.2fms platformThreads avg=%.1f max=%d "
                            + "occupiedSlots avg=%.1f max=%d externalWait=%.2fms",
                    model,
                    scenario,
                    completed,
                    failed,
                    throughputRps(),
                    p50LatencyNanos / 1_000_000.0,
                    p99LatencyNanos / 1_000_000.0,
                    avgPlatformThreads,
                    maxPlatformThreads,
                    avgOccupiedSlots,
                    maxOccupiedSlots,
                    avgExternalWaitNanos / 1_000_000.0
            );
        }
    }
}
