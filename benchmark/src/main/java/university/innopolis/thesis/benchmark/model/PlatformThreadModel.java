package university.innopolis.thesis.benchmark.model;

import java.util.concurrent.Executors;

/** Fixed pool of OS threads; a blocking call holds a pool thread. */
public final class PlatformThreadModel extends BlockingExecutorModel {

    public static final String NAME = "platform";

    public PlatformThreadModel(int poolSize) {
        super(NAME, Executors.newFixedThreadPool(poolSize));
    }
}
