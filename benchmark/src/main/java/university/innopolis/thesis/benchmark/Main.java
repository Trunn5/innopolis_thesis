package university.innopolis.thesis.benchmark;

import university.innopolis.thesis.benchmark.model.ConcurrencyModel;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class Main {

    public static void main(String[] rawArgs) throws Exception {
        Args args = Args.parse(rawArgs);

        ExternalService es = new ExternalServiceStub(args.delayMs(), args.externalLimit());

        Workload workload = new Workload(args.cpuIterations(), es);

        try (ConcurrencyModel model = args.model().create(args)) {
            long deadline = System.nanoTime() + args.durationSec() * 1_000_000_000L;
            List<Long> latencies = model.run(args.workers(), deadline, workload);

            printResults(args, model, latencies);
        }
    }

    private static void printResults(Args args, ConcurrencyModel model, List<Long> latencies) {
        Collections.sort(latencies);
        System.out.printf(Locale.ROOT,
                "model=%s workers=%d requests=%d throughput=%.1f req/s p50=%.2f ms p99=%.2f ms%n",
                model.name(), args.workers(), latencies.size(), latencies.size() / (double) args.durationSec(),
                percentileMs(latencies, 0.50), percentileMs(latencies, 0.99));
    }

    private static double percentileMs(List<Long> sorted, double p) {
        if (sorted.isEmpty()) {
            return 0;
        }
        return sorted.get((int) Math.ceil(p * sorted.size()) - 1) / 1_000_000.0;
    }

}
