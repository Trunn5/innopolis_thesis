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

/** Generates reproducible PNG charts from the matrix CSV without external plotting libraries. */
public final class GraphMain {
    private static final List<String> MODELS = List.of("platform", "virtual", "scala-future", "zio", "kotlin");
    private static final List<String> SCENARIOS = List.of("cpu", "io-below", "io-pool-bound", "io-stub-bound");
    private static final Color[] COLORS = {
            new Color(31, 78, 121), new Color(46, 125, 50), new Color(192, 120, 35),
            new Color(117, 78, 145), new Color(176, 58, 46)
    };

    private GraphMain() {}

    public static void main(String[] args) throws Exception {
        Map<String, String> options = parseArgs(args);
        Path csv = Path.of(options.getOrDefault("csv", "results/matrix.csv"));
        Path out = Path.of(options.getOrDefault("out", "results/graphs"));
        Files.createDirectories(out);
        List<Row> rows = read(csv);
        if (rows.isEmpty()) throw new IllegalArgumentException("No benchmark rows in " + csv);
        chart(rows, out.resolve("throughput-by-scenario.png"), "Throughput by scenario", "requests / second", Row::throughput);
        chart(rows, out.resolve("p99-by-scenario.png"), "Tail latency by scenario", "p99 latency (ms)", Row::p99);
        chart(rows, out.resolve("platform-threads-by-scenario.png"), "Platform threads by scenario", "average platform threads", Row::threads);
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
                    number(v, index, "throughput_rps"), number(v, index, "p99_ms"),
                    number(v, index, "avg_platform_threads")));
        }
        return result;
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
        Map<String, Map<String, Stats>> grouped = new LinkedHashMap<>();
        for (String scenario : SCENARIOS) {
            Map<String, Stats> models = new LinkedHashMap<>();
            for (String model : MODELS) models.put(model, new Stats());
            grouped.put(scenario, models);
        }
        for (Row row : rows) {
            Map<String, Stats> models = grouped.computeIfAbsent(row.scenario, ignored -> new LinkedHashMap<>());
            models.computeIfAbsent(row.model, ignored -> new Stats()).add(metric.value(row));
        }
        for (Map<String, Stats> models : grouped.values()) for (Stats stats : models.values()) max = Math.max(max, stats.mean());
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
            Map<String, Stats> models = grouped.get(scenario);
            int groupX = left + si * groupW;
            int startX = groupX + (groupW - MODELS.size() * (barW + 8)) / 2;
            int mi = 0;
            for (String model : MODELS) {
                Stats stats = models.get(model);
                double value = stats == null ? 0 : stats.mean();
                int barH = (int) (plotH * value / max);
                int x = startX + mi * (barW + 8), y = top + plotH - barH;
                g.setColor(COLORS[mi]); g.fillRect(x, y, barW, barH);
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
    private record Row(String model, String scenario, double throughput, double p99, double threads) {}
    private interface Metric { double value(Row row); }
    private static final class Stats {
        double sum; int count;
        void add(double value) { sum += value; count++; }
        double mean() { return count == 0 ? 0 : sum / count; }
    }
}
