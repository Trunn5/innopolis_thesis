package com.innopolis.thesis.benchmark.dashboard;

import com.innopolis.thesis.benchmark.harness.LiveStatus;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Small page over the benchmark. One run at a time, started as a child process
 * with the same classpath. The page reads the status file the child updates.
 */
public final class DashboardMain {

    private static final List<String> MODELS = List.of(
            "platform", "virtual", "scala-future", "zio", "kotlin"
    );
    private static final List<String> SCENARIOS = List.of(
            "cpu", "io-below", "io-nonblocking", "io-pool-bound", "io-stub-bound"
    );
    private static final int MAX_HISTORY = 200;

    private final Path resultsDir;
    private final Path statusFile;
    private final Path runsFile;
    private final Object runLock = new Object();
    private Process active;
    private volatile boolean batchRunning;

    private DashboardMain(Path resultsDir) {
        this.resultsDir = resultsDir;
        this.statusFile = resultsDir.resolve("status.json");
        this.runsFile = resultsDir.resolve("runs.jsonl");
    }

    public static void main(String[] args) throws Exception {
        Path results = Path.of(System.getenv().getOrDefault("BENCH_RESULTS", "results"));
        Files.createDirectories(results);
        int port = Integer.parseInt(System.getenv().getOrDefault("BENCH_PORT", "8080"));
        DashboardMain app = new DashboardMain(results);

        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/api/current", app::current);
        server.createContext("/api/runs", app::runs);
        server.createContext("/", app::page);
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.start();
        System.out.println("Dashboard on http://localhost:" + port);
        Thread.currentThread().join();
    }

    private void page(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            send(exchange, 405, "text/plain; charset=utf-8", "method");
            return;
        }
        try (InputStream page = DashboardMain.class.getResourceAsStream("/dashboard/index.html")) {
            if (page == null) {
                send(exchange, 500, "text/plain; charset=utf-8", "index.html missing");
                return;
            }
            send(exchange, 200, "text/html; charset=utf-8", page.readAllBytes());
        }
    }

    private void current(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            send(exchange, 405, "application/json; charset=utf-8", "{\"error\":\"method\"}");
            return;
        }
        if (!Files.exists(statusFile)) {
            send(exchange, 200, "application/json; charset=utf-8", "{\"state\":\"idle\"}");
            return;
        }
        send(exchange, 200, "application/json; charset=utf-8", Files.readString(statusFile));
    }

    private void runs(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        if ("GET".equals(method)) {
            send(exchange, 200, "application/json; charset=utf-8", historyJson());
            return;
        }
        if ("POST".equals(method)) {
            startRun(exchange);
            return;
        }
        send(exchange, 405, "application/json; charset=utf-8", "{\"error\":\"method\"}");
    }

    private void startRun(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String scenario = stringField(body, "scenario");
        int duration = intField(body, "durationSec", 5);
        if (!SCENARIOS.contains(scenario) || duration < 1 || duration > 120) {
            send(exchange, 400, "application/json; charset=utf-8",
                    "{\"error\":\"scenario or duration\"}");
            return;
        }

        synchronized (runLock) {
            if (batchRunning) {
                send(exchange, 409, "application/json; charset=utf-8", "{\"error\":\"run in progress\"}");
                return;
            }
            batchRunning = true;
            Thread batch = new Thread(() -> runBatch(scenario, duration), "benchmark-batch");
            batch.setDaemon(true);
            batch.start();
        }
        send(exchange, 202, "application/json; charset=utf-8", "{\"state\":\"starting\"}");
    }

    private void runBatch(String scenario, int duration) {
        try {
            for (String model : MODELS) {
                LiveStatus.toFile(statusFile).starting(model, scenario);
                String javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString();
                ProcessBuilder builder = new ProcessBuilder(
                        javaBin,
                        "-XX:MaxRAMPercentage=75.0",
                        "-cp",
                        absoluteClasspath(),
                        "com.innopolis.thesis.benchmark.Main",
                        "--model", model,
                        "--scenario", scenario,
                        "--duration-sec", Integer.toString(duration),
                        "--warmup-sec", "1",
                        "--status-file", statusFile.toString(),
                        "--csv", resultsDir.resolve("dashboard.csv").toString()
                );
                builder.inheritIO();
                active = builder.start();
                int code = active.waitFor();
                if (code != 0) {
                    LiveStatus.toFile(statusFile).fail(model + " exited with " + code);
                    return;
                }
            }
        } catch (IOException ex) {
            try {
                LiveStatus.toFile(statusFile).fail(ex.getMessage());
            } catch (IOException ignored) {
                System.err.println("status: " + ignored.getMessage());
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } finally {
            active = null;
            batchRunning = false;
        }
    }

    private String historyJson() throws IOException {
        if (!Files.exists(runsFile)) {
            return "{\"runs\":[]}";
        }
        List<String> lines = Files.readAllLines(runsFile).stream()
                .filter(line -> !line.isBlank())
                .toList();
        int from = Math.max(0, lines.size() - MAX_HISTORY);
        StringBuilder json = new StringBuilder();
        json.append("{\"runs\":[");
        for (int i = lines.size() - 1; i >= from; i--) {
            if (i != lines.size() - 1) {
                json.append(',');
            }
            json.append(lines.get(i));
        }
        json.append("]}");
        return json.toString();
    }

    private static String absoluteClasspath() {
        String raw = System.getProperty("java.class.path");
        Path base = Path.of(System.getProperty("user.dir"));
        StringBuilder classpath = new StringBuilder();
        for (String entry : raw.split(Pattern.quote(File.pathSeparator))) {
            if (classpath.length() > 0) {
                classpath.append(File.pathSeparator);
            }
            Path path = Path.of(entry);
            classpath.append(path.isAbsolute() ? path : base.resolve(path).normalize());
        }
        return classpath.toString();
    }

    private static String stringField(String json, String name) {
        Matcher matcher = Pattern.compile("\"" + name + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static int intField(String json, String name, int fallback) {
        Matcher matcher = Pattern.compile("\"" + name + "\"\\s*:\\s*(\\d+)").matcher(json);
        if (!matcher.find()) {
            return fallback;
        }
        return Integer.parseInt(matcher.group(1));
    }

    private static void send(HttpExchange exchange, int status, String type, String body) throws IOException {
        send(exchange, status, type, body.getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange exchange, int status, String type, byte[] body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }
}
