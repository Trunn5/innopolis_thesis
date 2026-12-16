package com.innopolis.thesis.benchmark;

import com.innopolis.thesis.benchmark.coroutines.ComparisonCoroutine;
import com.innopolis.thesis.benchmark.future.ComparisonFuture;
import com.innopolis.thesis.benchmark.harness.ComparisonAdapter;
import com.innopolis.thesis.benchmark.harness.ComparisonService;
import com.innopolis.thesis.benchmark.harness.ComparisonService.Request;
import com.innopolis.thesis.benchmark.zio.ComparisonZio;
import com.sun.management.OperatingSystemMXBean;
import java.lang.management.ManagementFactory;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.ToLongFunction;

public final class ComparisonMain {
    private static final int CLIENTS = 32;
    private static final long SECOND = 1_000_000_000L;

    private static ComparisonAdapter adapter(String model, boolean async) {
        return adapter(model, async, CLIENTS);
    }

    static ComparisonAdapter adapter(String model, boolean async, int workers) {
        return switch (model) {
            case "scala" -> new ComparisonFuture(async, workers);
            case "zio" -> new ComparisonZio(async);
            case "kotlin" -> new ComparisonCoroutine(async);
            case "virtual", "java", "small" -> new ComparisonAdapter() {
                final boolean virtual = model.equals("virtual");
                final ExecutorService pool = virtual ? Executors.newVirtualThreadPerTaskExecutor()
                        : Executors.newFixedThreadPool(async || model.equals("small") ? 8 : workers);

                public CompletableFuture<Void> submit(Request r) {
                    if (async && !virtual) {
                        return CompletableFuture.runAsync(r::compute, pool)
                                .thenComposeAsync(v -> r.async(), pool).thenRunAsync(() -> {}, pool);
                    }
                    return CompletableFuture.runAsync(() -> {
                        r.compute();
                        try {
                            if (async) r.async().join();
                            else r.blocking();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new CompletionException(e);
                        }
                    }, pool);
                }
                public void close() { pool.close(); }
            };
            default -> throw new IllegalArgumentException(model);
        };
    }

    private record Completion(Request request, Throwable error) {}
    private record Sample(Request request, long observed) {
        long latency() { return observed - request.ready; }
    }

    private static void send(ComparisonAdapter adapter, Request r, BlockingQueue<Completion> queue) {
        adapter.submit(r).whenComplete((v, error) -> {
            r.completionThread = Thread.currentThread().isVirtual() ? "virtual" : Thread.currentThread().getName();
            queue.add(new Completion(r, error));
        });
    }

    private static long p99(List<Sample> samples) {
        long[] sorted = samples.stream().mapToLong(Sample::latency).sorted().toArray();
        return sorted[(int) Math.ceil(sorted.length * 0.99) - 1];
    }

    private static double mean(List<Sample> samples, ToLongFunction<Request> measure) {
        return samples.stream().map(Sample::request).mapToLong(measure).average().orElseThrow() / 1e6;
    }

    private static void run(ComparisonAdapter adapter, ComparisonService service, int seconds,
                            boolean measured) throws Exception {
        var os = ManagementFactory.getPlatformMXBean(OperatingSystemMXBean.class);
        var threads = ManagementFactory.getThreadMXBean();
        var queue = new LinkedBlockingQueue<Completion>();
        var samples = new ArrayList<Sample>();
        service.resetPeak();
        threads.resetPeakThreadCount();
        long cpu = os.getProcessCpuTime();
        long start = System.nanoTime();
        long stop = start + seconds * SECOND;
        int outstanding = CLIENTS;
        for (int i = 0; i < CLIENTS; i++) send(adapter, service.new Request(start), queue);
        while (outstanding > 0) {
            var c = queue.poll(10, TimeUnit.SECONDS);
            long now = System.nanoTime();
            if (c == null) throw new TimeoutException("no completion in 10 s");
            if (c.error != null) throw new ExecutionException(c.error);
            samples.add(new Sample(c.request, now));
            if (now < stop) send(adapter, service.new Request(now), queue);
            else outstanding--;
        }
        long elapsed = samples.getLast().observed - start;
        long cpuUsed = os.getProcessCpuTime() - cpu;
        int peakThreads = threads.getPeakThreadCount();
        if (service.active() != 0 || !queue.isEmpty()) throw new IllegalStateException("drain failed");
        if (!measured) return;
        for (var s : samples) {
            var r = s.request;
            if (!(r.ready <= r.started && r.started <= r.submitted && r.submitted <= r.admitted
                    && r.admitted <= r.released && r.released <= r.published && r.published <= s.observed)
                    || r.checksum != ComparisonService.mix(r.ready) || r.completionThread.equals("service-timer")
                    || r.cpuThread.equals("service-timer") || r.publishThread.equals("service-timer"))
                throw new IllegalStateException("invalid stage order or timer usage");
        }
        var inner = samples.stream().filter(s -> s.observed >= start + SECOND && s.observed < stop - SECOND).toList();
        var first = samples.getFirst().request;
        int n = samples.size();
        double hold = mean(samples, r -> r.released - r.admitted);
        System.out.println("successes,elapsed_s,rps,p99_ms,inner_n,inner_p99_ms,cpu_us,peak_threads,peak_calls,mean_calls,dispatch_ms,setup_ms,admission_ms,hold_ms,publish_ms,observe_ms,cpu_thread,service_thread,publish_thread,completion_thread");
        System.out.printf(Locale.ROOT,
                "%d,%.9f,%.4f,%.5f,%d,%.5f,%.4f,%d,%d,%.4f,%.5f,%.5f,%.5f,%.5f,%.5f,%.5f,%s,%s,%s,%s%n",
                n, elapsed / 1e9, n * 1e9 / elapsed, p99(samples) / 1e6, inner.size(),
                inner.isEmpty() ? 0 : p99(inner) / 1e6, cpuUsed / 1e3 / n, peakThreads,
                service.resetPeak(), n * hold * 1e6 / elapsed, mean(samples, r -> r.started - r.ready),
                mean(samples, r -> r.submitted - r.started), mean(samples, r -> r.admitted - r.submitted),
                hold, mean(samples, r -> r.published - r.released),
                samples.stream().mapToLong(s -> s.observed - s.request.published).average().orElseThrow() / 1e6,
                first.cpuThread, first.serviceThread, first.publishThread, first.completionThread);
    }

    public static void main(String[] args) throws Exception {
        boolean async = switch (args[1]) {
            case "sync" -> false;
            case "async" -> true;
            default -> throw new IllegalArgumentException(args[1]);
        };
        if (async && args[0].equals("small")) throw new IllegalArgumentException("sync control only");
        try (var service = new ComparisonService(Integer.parseInt(args[2]), 20);
             var adapter = adapter(args[0], async)) {
            run(adapter, service, Integer.parseInt(args[3]), false);
            run(adapter, service, Integer.parseInt(args[4]), true);
        }
    }
}
