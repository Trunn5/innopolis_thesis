package university.innopolis.thesis.benchmark;

import java.util.HashMap;
import java.util.Map;

public record Args(
        ModelKind model,
        int workers,
        int poolSize,
        int durationSec,
        int cpuIterations,
        int delayMs,
        int externalLimit
) {

    public static Args parse(String[] args) {
        Map<String, String> opts = new HashMap<>();
        for (int i = 0; i + 1 < args.length; i += 2) {
            opts.put(args[i].replaceFirst("^--", ""), args[i + 1]);
        }

        return new Args(
                ModelKind.fromString(opts.getOrDefault("model", "platform")),
                Integer.parseInt(opts.getOrDefault("workers", "64")),
                Integer.parseInt(opts.getOrDefault("pool-size", "8")),
                Integer.parseInt(opts.getOrDefault("duration-sec", "5")),
                Integer.parseInt(opts.getOrDefault("cpu-iterations", "1000")),
                Integer.parseInt(opts.getOrDefault("delay-ms", "20")),
                Integer.parseInt(opts.getOrDefault("external-limit", "32"))
        );
    }
}
