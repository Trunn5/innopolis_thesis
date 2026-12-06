package university.innopolis.thesis.benchmark.model;

import java.util.concurrent.Executors;

/** One virtual thread per worker; the same blocking loop as {@link PlatformThreadModel}. */
public final class VirtualThreadModel extends BlockingExecutorModel {

    public static final String NAME = "virtual";

    public VirtualThreadModel() {
        super(NAME, Executors.newVirtualThreadPerTaskExecutor());
    }
}
