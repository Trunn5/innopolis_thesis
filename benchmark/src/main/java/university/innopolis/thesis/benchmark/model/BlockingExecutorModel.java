package university.innopolis.thesis.benchmark.model;

import university.innopolis.thesis.benchmark.Workload;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

/**
 * Blocking request loop on a Java executor. Subclasses differ only in the executor,
 * so platform and virtual threads run exactly the same loop.
 */
public abstract class BlockingExecutorModel implements ConcurrencyModel {

    private final String name;
    private final ExecutorService executor;

    protected BlockingExecutorModel(String name, ExecutorService executor) {
        this.name = name;
        this.executor = executor;
    }

    @Override
    public final String name() {
        return name;
    }

    @Override
    public List<Long> run(int workers, long deadlineNanos, Workload workload) throws Exception {
        List<Callable<List<Long>>> loops = new ArrayList<>();
        for (int i = 0; i < workers; i++) {
            loops.add(() -> {
                List<Long> latencies = new ArrayList<>();
                while (System.nanoTime() < deadlineNanos) {
                    long start = System.nanoTime();
                    workload.handle();
                    latencies.add(System.nanoTime() - start);
                }
                return latencies;
            });
        }
        List<Long> all = new ArrayList<>();
        for (Future<List<Long>> result : executor.invokeAll(loops)) {
            all.addAll(result.get());
        }
        return all;
    }

    @Override
    public void close() {
        executor.shutdown();
    }
}
