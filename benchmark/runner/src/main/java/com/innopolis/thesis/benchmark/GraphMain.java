package com.innopolis.thesis.benchmark;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.imageio.ImageIO;

/** Generates reproducible PNG charts from the validated median/CI summary. */
public final class GraphMain {
    private static final List<String> MODELS = List.of("platform", "virtual", "scala-future", "zio", "kotlin");
    private static final List<String> SCENARIOS = List.of("cpu", "io-below", "io-nonblocking", "io-pool-bound", "io-stub-bound");
    private static final Color[] COLORS = {
            new Color(31, 78, 121), new Color(46, 125, 50), new Color(192, 120, 35),
            new Color(117, 78, 145), new Color(176, 58, 46)
    };

    private GraphMain() {}

    public static void main(String[] args) throws Exception {
        Map<String, String> options = parseArgs(args);
        if (options.containsKey("validated-raw")) {
            requireValidatedRaw(Path.of(options.get("validated-raw")));
        }
        Path summary = Path.of(options.getOrDefault("summary", options.getOrDefault("csv", "results/matrix.summary.csv")));
        Path out = Path.of(options.getOrDefault("out", "results/graphs"));
        Files.createDirectories(out);
        List<Row> rows = read(summary);
        if (rows.isEmpty()) throw new IllegalArgumentException("No benchmark summary rows in " + summary);
        throughputChart(rows, out.resolve("throughput-by-scenario.png"));
        chart(rows, out.resolve("p99-by-scenario.png"), "Tail latency by scenario", "p99 latency (ms)",
                metric(Row::p99, Row::p99Low, Row::p99High));
        chart(rows, out.resolve("platform-threads-by-scenario.png"), "Platform threads by scenario", "average platform threads",
                metric(Row::threads, Row::threadsLow, Row::threadsHigh));
        System.out.println("Graphs written to " + out.toAbsolutePath());
    }

    private static List<Row> read(Path path) throws IOException {
        List<String> lines = Files.readAllLines(path);
        if (lines.size() < 2) return List.of();
        String[] header = lines.get(0).split(",");
        Map<String, Integer> index = new LinkedHashMap<>();
        for (int i = 0; i < header.length; i++) index.put(header[i], i);
        List<Row> result = new ArrayList<>();
        for (String line : lines.subList(1, lines.size())) {
            if (line.isBlank()) continue;
            String[] v = line.split(",");
            result.add(new Row(
                    normalizeModel(value(v, index, "model")), value(v, index, "scenario"),
                    number(v, index, "throughput_rps_median"), number(v, index, "throughput_rps_ci95_low"),
                    number(v, index, "throughput_rps_ci95_high"), number(v, index, "p99_ms_median"),
                    number(v, index, "p99_ms_ci95_low"), number(v, index, "p99_ms_ci95_high"),
                    number(v, index, "avg_platform_threads_median"),
                    number(v, index, "avg_platform_threads_ci95_low"),
                    number(v, index, "avg_platform_threads_ci95_high")));
        }
        return result;
    }

    private static void requireValidatedRaw(Path path) throws IOException {
        if (!Files.isRegularFile(path)) {
            throw new IllegalArgumentException("Validated raw CSV does not exist: " + path);
        }
        String header = Files.readAllLines(path).stream().findFirst().orElse("");
        for (String required : List.of("run_id", "repeat_id", "jdk_version", "git_commit", "manifest")) {
            if (!header.contains(required)) {
                throw new IllegalArgumentException("Validated raw CSV is missing provenance column: " + required);
            }
        }
    }

    private static void throughputChart(List<Row> rows, Path output) throws IOException {
        int left = 300, right = 1230;
        BufferedImage image = new BufferedImage(1450, 1330, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        double max = Math.max(1, rows.stream().mapToDouble(Row::throughputHigh).max().orElseThrow());
        double min = rows.stream().mapToDouble(Row::throughputLow).filter(v -> v > 0).min().orElse(1);
        int start = (int) Math.floor(Math.log10(min)), end = Math.max(start + 1, (int) Math.ceil(Math.log10(max)));
        java.util.function.DoubleToIntFunction x = v ->
                left + (int) Math.round((Math.log10(v) - start) * (right - left) / (end - start));
        g.setFont(new Font("SansSerif", Font.PLAIN, 30));
        for (int i = start; i <= end; i++) {
            int tick = x.applyAsInt(Math.pow(10, i));
            g.setColor(new Color(212, 219, 226));
            g.drawLine(tick, 75, tick, 1300);
            g.setColor(Color.DARK_GRAY);
            String label = new java.text.DecimalFormat("0.########", java.text.DecimalFormatSymbols.getInstance(Locale.ROOT)).format(Math.pow(10, i));
            g.drawString(label, tick - g.getFontMetrics().stringWidth(label) / 2, 52);
        }
        g.drawString("rps (log)", 22, 52);
        g.drawString("Median", 1310, 52);
        for (int i = 0; i < SCENARIOS.size(); i++) {
            String scenario = SCENARIOS.get(i);
            int top = 85 + i * 244;
            g.setFont(new Font("SansSerif", Font.BOLD, 32));
            g.setColor(new Color(20, 54, 83));
            g.drawString(scenario, 22, top + 26);
            g.setFont(new Font("SansSerif", Font.PLAIN, 30));
            for (Row row : rows) {
                if (!row.scenario.equals(scenario)) continue;
                int m = MODELS.indexOf(row.model);
                int y = top + 60 + m * 40;
                g.setColor(Color.DARK_GRAY);
                g.drawString(row.model, 45, y + 10);
                String label = format(row.throughput);
                g.drawString(label, 1420 - g.getFontMetrics().stringWidth(label), y + 10);
                if (row.throughput <= 0) continue;
                g.setColor(COLORS[m]);
                g.setStroke(new BasicStroke(5));
                if (row.throughputLow > 0)
                    g.drawLine(x.applyAsInt(row.throughputLow), y, x.applyAsInt(row.throughputHigh), y);
                g.fillOval(x.applyAsInt(row.throughput) - 10, y - 10, 20, 20);
            }
        }
        g.dispose();
        ImageIO.write(image, "png", output.toFile());
    }

    private static void chart(List<Row> rows, Path output, String title, String axis, Metric metric) throws IOException {
        int width = 1400, height = 800;
        int left = 120, right = 40, top = 80, bottom = 150;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(Color.WHITE); g.fillRect(0, 0, width, height);
        g.setColor(new Color(25, 25, 25)); g.setFont(new Font("SansSerif", Font.BOLD, 28));
        g.drawString(title, left, 42);
        g.setFont(new Font("SansSerif", Font.PLAIN, 18)); g.drawString(axis, 18, top - 22);
        double max = 0;
        Map<String, Map<String, Row>> grouped = new LinkedHashMap<>();
        for (String scenario : SCENARIOS) {
            Map<String, Row> models = new LinkedHashMap<>();
            grouped.put(scenario, models);
        }
        for (Row row : rows) {
            Map<String, Row> models = grouped.computeIfAbsent(row.scenario, ignored -> new LinkedHashMap<>());
            models.put(row.model, row);
        }
        for (Map<String, Row> models : grouped.values()) for (Row row : models.values()) max = Math.max(max, metric.high(row));
        max = niceMax(max);
        int plotW = width - left - right, plotH = height - top - bottom;
        g.setColor(new Color(220, 220, 220)); g.setStroke(new BasicStroke(1f));
        for (int i = 0; i <= 5; i++) {
            int y = top + plotH - (int) (plotH * i / 5.0);
            g.drawLine(left, y, width - right, y);
            g.setColor(new Color(80, 80, 80)); g.setFont(new Font("SansSerif", Font.PLAIN, 15));
            g.drawString(format(max * i / 5.0), 35, y + 5);
            g.setColor(new Color(220, 220, 220));
        }
        int groups = grouped.size(), groupW = plotW / Math.max(1, groups);
        int barW = Math.max(16, Math.min(42, groupW / 8));
        for (int si = 0; si < groups; si++) {
            String scenario = new ArrayList<>(grouped.keySet()).get(si);
            Map<String, Row> models = grouped.get(scenario);
            int groupX = left + si * groupW;
            int startX = groupX + (groupW - MODELS.size() * (barW + 8)) / 2;
            int mi = 0;
            for (String model : MODELS) {
                Row row = models.get(model);
                double value = row == null ? 0 : metric.value(row);
                int barH = (int) (plotH * value / max);
                int x = startX + mi * (barW + 8), y = top + plotH - barH;
                g.setColor(COLORS[mi]); g.fillRect(x, y, barW, barH);
                if (row != null) {
                    int lowY = top + plotH - (int) (plotH * metric.low(row) / max);
                    int highY = top + plotH - (int) (plotH * metric.high(row) / max);
                    int centerX = x + barW / 2;
                    g.setColor(new Color(35, 35, 35));
                    g.setStroke(new BasicStroke(2f));
                    g.drawLine(centerX, highY, centerX, lowY);
                    g.drawLine(centerX - 6, highY, centerX + 6, highY);
                    g.drawLine(centerX - 6, lowY, centerX + 6, lowY);
                }
                g.setColor(new Color(50, 50, 50)); g.setFont(new Font("SansSerif", Font.PLAIN, 13));
                if (barH > 22) g.drawString(format(value), x - 5, y - 5);
                mi++;
            }
            g.setColor(new Color(50, 50, 50)); g.setFont(new Font("SansSerif", Font.PLAIN, 16));
            g.drawString(scenarioLabel(scenario), groupX + 10, height - 90);
        }
        int legendY = height - 45, legendX = left;
        g.setFont(new Font("SansSerif", Font.PLAIN, 15));
        for (int i = 0; i < MODELS.size(); i++) {
            g.setColor(COLORS[i]); g.fillRect(legendX, legendY - 13, 16, 16);
            g.setColor(new Color(40, 40, 40)); g.drawString(MODELS.get(i), legendX + 22, legendY);
            legendX += 190;
        }
        g.dispose();
        ImageIO.write(image, "png", output.toFile());
    }

    private static double niceMax(double value) { return value <= 0 ? 1 : Math.ceil(value * 1.15); }
    private static String format(double value) { return String.format(Locale.ROOT, "%.1f", value); }
    private static String scenarioLabel(String value) {
        return switch (value) {
            case "io-below" -> "io-below";
            case "io-pool-bound" -> "io-pool-bound";
            case "io-stub-bound" -> "io-stub-bound";
            default -> value;
        };
    }
    private static String normalizeModel(String value) {
        return switch (value) {
            case "platform-threads" -> "platform";
            case "virtual-threads" -> "virtual";
            case "kotlin-coroutines" -> "kotlin";
            default -> value;
        };
    }
    private static String value(String[] row, Map<String, Integer> index, String key) { return row[index.get(key)]; }
    private static double number(String[] row, Map<String, Integer> index, String key) { return Double.parseDouble(value(row, index, key)); }
    private static Map<String, String> parseArgs(String[] args) {
        Map<String, String> result = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i++) {
            String key = args[i].replaceFirst("^--", "");
            result.put(key, i + 1 < args.length ? args[++i] : "true");
        }
        return result;
    }
    private record Row(
            String model,
            String scenario,
            double throughput,
            double throughputLow,
            double throughputHigh,
            double p99,
            double p99Low,
            double p99High,
            double threads,
            double threadsLow,
            double threadsHigh
    ) {}
    private interface Metric {
        double value(Row row);
        double low(Row row);
        double high(Row row);
    }

    private static Metric metric(java.util.function.ToDoubleFunction<Row> value,
                                 java.util.function.ToDoubleFunction<Row> low,
                                 java.util.function.ToDoubleFunction<Row> high) {
        return new Metric() {
            public double value(Row row) { return value.applyAsDouble(row); }
            public double low(Row row) { return low.applyAsDouble(row); }
            public double high(Row row) { return high.applyAsDouble(row); }
        };
    }
}
