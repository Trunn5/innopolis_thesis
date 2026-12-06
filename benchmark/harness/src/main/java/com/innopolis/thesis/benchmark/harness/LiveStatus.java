package com.innopolis.thesis.benchmark.harness;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Locale;

/**
 * Overwrites one JSON file while a run is in progress and appends a line when it finishes.
 * Used by the dashboard. Matrix runs leave this disabled, so the file write is not in those numbers.
 */
public final class LiveStatus {

    private final Path statusFile;
    private final Path runsFile;
    private String model = "";
    private String scenario = "";
    private String phase = "idle";
    private long phaseStartNanos = System.nanoTime();

    private LiveStatus(Path statusFile, Path runsFile) {
        this.statusFile = statusFile;
        this.runsFile = runsFile;
    }

    public static LiveStatus disabled() {
        return new LiveStatus(null, null);
    }

    public static LiveStatus toFile(Path statusFile) throws IOException {
        Path parent = statusFile.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path runsFile = statusFile.resolveSibling("runs.jsonl");
        return new LiveStatus(statusFile, runsFile);
    }

    public synchronized void starting(String model, String scenario) {
        this.model = model;
        this.scenario = scenario;
        this.phase = "starting";
        this.phaseStartNanos = System.nanoTime();
        publish(0, 0, 0, null);
    }

    public synchronized void begin(String model, String scenario) {
        this.model = model;
        this.scenario = scenario;
        phase("warmup");
    }

    public synchronized void phase(String phase) {
        this.phase = phase;
        this.phaseStartNanos = System.nanoTime();
        publish(0, 0, 0, null);
    }

    public synchronized void observe(long completed, int platformThreads, int occupiedSlots) {
        publish(completed, platformThreads, occupiedSlots, null);
    }

    public synchronized void finish(Meter.RunResult result) {
        this.phase = "finished";
        String json = resultJson(result);
        writeStatus(json);
        appendRun(json);
    }

    public synchronized void fail(String message) {
        this.phase = "failed";
        publish(0, 0, 0, message);
    }

    private void publish(long completed, int platformThreads, int occupiedSlots, String message) {
        double elapsedSec = (System.nanoTime() - phaseStartNanos) / 1_000_000_000.0;
        double throughput = "running".equals(phase) && elapsedSec > 0 ? completed / elapsedSec : 0;
        StringBuilder json = new StringBuilder(256);
        json.append('{');
        field(json, "state", phase);
        field(json, "model", model);
        field(json, "scenario", scenario);
        number(json, "elapsedSec", elapsedSec);
        number(json, "completed", completed);
        number(json, "failedCount", 0L);
        number(json, "throughputRps", throughput);
        number(json, "occupiedSlots", (long) occupiedSlots);
        number(json, "platformThreads", (long) platformThreads);
        if (message != null) {
            field(json, "message", message);
        }
        json.append('}');
        writeStatus(json.toString());
    }

    private String resultJson(Meter.RunResult result) {
        StringBuilder json = new StringBuilder(384);
        json.append('{');
        field(json, "state", "finished");
        field(json, "model", result.model());
        field(json, "scenario", result.scenario());
        number(json, "elapsedSec", result.elapsedNanos() / 1_000_000_000.0);
        number(json, "completed", result.completed());
        number(json, "failedCount", result.failed());
        number(json, "timedOut", result.timedOut());
        number(json, "slotsAfterCancel", (long) result.slotsAfterCancel());
        number(json, "throughputRps", result.throughputRps());
        number(json, "occupiedSlots", (long) result.maxOccupiedSlots());
        number(json, "platformThreads", result.avgPlatformThreads());
        number(json, "p50Ms", result.p50LatencyNanos() / 1_000_000.0);
        number(json, "p99Ms", result.p99LatencyNanos() / 1_000_000.0);
        number(json, "externalWaitMs", result.avgExternalWaitNanos() / 1_000_000.0);
        json.append('}');
        return json.toString();
    }

    private static void field(StringBuilder json, String name, String value) {
        if (json.length() > 1) {
            json.append(',');
        }
        json.append('"').append(name).append("\":\"").append(escape(value)).append('"');
    }

    private static void number(StringBuilder json, String name, double value) {
        if (json.length() > 1) {
            json.append(',');
        }
        double safe = Double.isFinite(value) ? value : 0;
        json.append('"').append(name).append("\":");
        json.append(String.format(Locale.ROOT, "%.2f", safe));
    }

    private static void number(StringBuilder json, String name, long value) {
        if (json.length() > 1) {
            json.append(',');
        }
        json.append('"').append(name).append("\":").append(value);
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private void writeStatus(String json) {
        if (statusFile == null) {
            return;
        }
        try {
            Path tmp = statusFile.resolveSibling(statusFile.getFileName().toString() + ".tmp");
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, statusFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, statusFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            System.err.println("status file: " + ex.getMessage());
        }
    }

    private void appendRun(String json) {
        if (runsFile == null) {
            return;
        }
        try {
            Files.writeString(
                    runsFile,
                    json + "\n",
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND
            );
        } catch (IOException ex) {
            System.err.println("runs file: " + ex.getMessage());
        }
    }
}
