package com.innopolis.thesis.benchmark;

import com.innopolis.thesis.benchmark.coroutines.CoroutineModel;
import com.innopolis.thesis.benchmark.future.FutureModel;
import com.innopolis.thesis.benchmark.harness.ConcurrencyModel;
import com.innopolis.thesis.benchmark.harness.LiveStatus;
import com.innopolis.thesis.benchmark.harness.Meter;
import com.innopolis.thesis.benchmark.harness.StubExternalService;
import com.innopolis.thesis.benchmark.harness.Workload;
import com.innopolis.thesis.benchmark.platform.PlatformModel;
import com.innopolis.thesis.benchmark.virtualthreads.VirtualModel;
import com.innopolis.thesis.benchmark.zio.ZioModel;

import java.nio.file.Path;
import java.net.InetAddress;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class Main {

    public static void main(String[] args) throws Exception {
        Map<String, String> options = parseArgs(args);
        applyScenarioDefaults(options);

        String scenario = options.getOrDefault("scenario", "custom");
        String modelName = options.getOrDefault("model", "platform");
        int inFlight = Integer.parseInt(options.getOrDefault("in-flight", "32"));
        int poolSize = Integer.parseInt(options.getOrDefault("pool-size", String.valueOf(inFlight)));
        int durationSec = Integer.parseInt(options.getOrDefault("duration-sec", "5"));
        int warmupSec = Integer.parseInt(options.getOrDefault("warmup-sec", "2"));
        int computeIterations = Integer.parseInt(options.getOrDefault("compute-iterations", "1000"));
        int externalCalls = Integer.parseInt(options.getOrDefault("external-calls", "1"));
        int externalDelayMs = Integer.parseInt(options.getOrDefault("external-delay-ms", "10"));
        int externalLimit = Integer.parseInt(options.getOrDefault("external-limit", "16"));
        int timeoutMs = Integer.parseInt(options.getOrDefault("timeout-ms", "0"));
        boolean fanOut = Boolean.parseBoolean(options.getOrDefault("fan-out", "false"));
        String runId = options.getOrDefault("run-id", "manual-" + UUID.randomUUID());
        int repeatId = Integer.parseInt(options.getOrDefault("repeat-id", "1"));
        String jdkVersion = options.getOrDefault("jdk-version", System.getProperty("java.version", "unknown"));
        String gitCommit = options.getOrDefault("git-commit", "unknown");
        String host = options.getOrDefault("host", localHost());
        int cpuCount = Integer.parseInt(options.getOrDefault(
                "cpu-count", Integer.toString(Runtime.getRuntime().availableProcessors())));
        String command = options.getOrDefault("command", "manual");
        String manifest = options.getOrDefault("manifest", "unknown");
        String requestedWaitMode = options.getOrDefault("wait-mode", "blocking").toLowerCase(Locale.ROOT);
        // Fan-out always uses the cancellable async handle. The individual
        // adapters may wait for it differently, so do not label this row as
        // ordinary sequential blocking/nonblocking I/O.
        String waitMode = fanOut ? "fanout" : requestedWaitMode;
        Path csvOutput = options.containsKey("csv") ? Path.of(options.get("csv")) : null;
        LiveStatus live = options.containsKey("status-file")
                ? LiveStatus.toFile(Path.of(options.get("status-file")))
                : LiveStatus.disabled();

        boolean virtual = isVirtual(modelName);
        int reportedPoolSize = virtual ? 0 : poolSize;

        StubExternalService externalService = new StubExternalService(
                Duration.ofMillis(externalDelayMs).toNanos(),
                externalLimit
        );
        Workload workload = new Workload(
                computeIterations,
                externalCalls,
                externalService,
                fanOut,
                Duration.ofMillis(timeoutMs).toNanos(),
                waitMode
        );

        try (ConcurrencyModel model = createModel(modelName, poolSize)) {
            Meter meter = new Meter(externalService);
            Meter.RunConfig config = new Meter.RunConfig(
                    scenario,
                    reportedPoolSize,
                    externalLimit,
                    externalDelayMs,
                    externalCalls,
                    fanOut,
                    timeoutMs,
                    waitMode,
                    inFlight,
                    Duration.ofSeconds(durationSec),
                    csvOutput,
                    Duration.ofSeconds(warmupSec),
                    runId,
                    repeatId,
                    jdkVersion,
                    gitCommit,
                    host,
                    cpuCount,
                    command,
                    manifest
            );

            System.out.printf(
                    Locale.ROOT,
                    "Running model=%s scenario=%s inFlight=%d poolSize=%s duration=%ds warmup=%ds "
                            + "externalDelay=%dms externalLimit=%d externalCalls=%d fanOut=%s timeout=%dms waitMode=%s%n",
                    model.name(),
                    scenario,
                    inFlight,
                    virtual ? "n/a" : Integer.toString(poolSize),
                    durationSec,
                    warmupSec,
                    externalDelayMs,
                    externalLimit,
                    externalCalls,
                    fanOut,
                    timeoutMs,
                    waitMode
            );

            Meter.RunResult result = meter.measure(model, config, workload, live);
            System.out.println(result);
            if (csvOutput != null) {
                System.out.println("CSV written to " + csvOutput.toAbsolutePath());
            }
        } finally {
            externalService.close();
        }
    }

    private static boolean isVirtual(String modelName) {
        String normalized = modelName.toLowerCase(Locale.ROOT);
        return normalized.equals("virtual") || normalized.equals("virtual-threads");
    }

    private static String localHost() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception ignored) {
            return "unknown";
        }
    }

    private static ConcurrencyModel createModel(String modelName, int poolSize) {
        return switch (modelName.toLowerCase(Locale.ROOT)) {
            case "platform", "platform-threads" -> new PlatformModel(poolSize);
            case "virtual", "virtual-threads" -> new VirtualModel();
            case "scala-future", "future" -> new FutureModel(poolSize);
            case "zio" -> new ZioModel(poolSize);
            case "kotlin", "kotlin-coroutines" -> new CoroutineModel(poolSize);
            default -> throw new IllegalArgumentException(
                    "Unknown model: " + modelName
                            + ". Use platform, virtual, scala-future, zio, kotlin."
            );
        };
    }

    private static void applyScenarioDefaults(Map<String, String> options) {
        String scenario = options.getOrDefault("scenario", "custom").toLowerCase(Locale.ROOT);
        options.put("scenario", scenario);
        int cpus = Math.max(1, Runtime.getRuntime().availableProcessors());
        switch (scenario) {
            case "custom" -> {
            }
            case "cpu" -> {
                putDefault(options, "compute-iterations", "1000000");
                putDefault(options, "external-calls", "0");
                putDefault(options, "external-delay-ms", "0");
                putDefault(options, "external-limit", "1");
                putDefault(options, "in-flight", Integer.toString(cpus));
                putDefault(options, "pool-size", Integer.toString(cpus));
            }
            case "io-below" -> {
                putDefault(options, "compute-iterations", "1000");
                putDefault(options, "external-calls", "1");
                putDefault(options, "external-delay-ms", "20");
                putDefault(options, "external-limit", "64");
                putDefault(options, "in-flight", "8");
                putDefault(options, "pool-size", "16");
            }
            case "io-pool-bound" -> {
                putDefault(options, "compute-iterations", "100");
                putDefault(options, "external-calls", "1");
                putDefault(options, "external-delay-ms", "50");
                putDefault(options, "external-limit", "128");
                putDefault(options, "in-flight", "64");
                putDefault(options, "pool-size", "4");
            }
            case "io-stub-bound" -> {
                putDefault(options, "compute-iterations", "100");
                putDefault(options, "external-calls", "1");
                putDefault(options, "external-delay-ms", "50");
                putDefault(options, "external-limit", "8");
                putDefault(options, "in-flight", "64");
                putDefault(options, "pool-size", "64");
            }
            case "io-nonblocking" -> {
                putDefault(options, "compute-iterations", "1000");
                putDefault(options, "external-calls", "1");
                putDefault(options, "external-delay-ms", "20");
                putDefault(options, "external-limit", "64");
                putDefault(options, "in-flight", "64");
                putDefault(options, "pool-size", Integer.toString(cpus));
                putDefault(options, "wait-mode", "nonblocking");
            }
            case "fanout" -> {
                putDefault(options, "compute-iterations", "100");
                putDefault(options, "external-calls", "4");
                putDefault(options, "external-delay-ms", "20");
                putDefault(options, "external-limit", "64");
                putDefault(options, "in-flight", "8");
                putDefault(options, "pool-size", "16");
                putDefault(options, "fan-out", "true");
            }
            case "cancel" -> {
                putDefault(options, "compute-iterations", "100");
                putDefault(options, "external-calls", "4");
                putDefault(options, "external-delay-ms", "50");
                putDefault(options, "external-limit", "64");
                putDefault(options, "timeout-ms", "15");
                putDefault(options, "in-flight", "8");
                putDefault(options, "pool-size", "16");
                putDefault(options, "fan-out", "true");
            }
            default -> throw new IllegalArgumentException(
                    "Unknown scenario: " + scenario
                            + ". Use custom, cpu, io-below, io-nonblocking, io-pool-bound, io-stub-bound, fanout, cancel."
            );
        }
    }

    private static void putDefault(Map<String, String> options, String key, String value) {
        options.putIfAbsent(key, value);
    }

    private static Map<String, String> parseArgs(String[] args) {
        Map<String, String> options = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if (!arg.startsWith("--")) {
                throw new IllegalArgumentException("Unexpected argument: " + arg);
            }
            String key = arg.substring(2);
            if (i + 1 >= args.length || args[i + 1].startsWith("--")) {
                options.put(key, "true");
            } else {
                options.put(key, args[++i]);
            }
        }
        return options;
    }
}
