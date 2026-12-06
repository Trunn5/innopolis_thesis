package university.innopolis.thesis.benchmark;

/**
 * One request: a CPU loop, then a call to an external service.
 */
public final class Workload {

    private static volatile int sink;

    private final int cpuIterations;
    private final ExternalService externalService;

    public Workload(int cpuIterations, ExternalService externalService) {
        this.cpuIterations = cpuIterations;
        this.externalService = externalService;
    }

    public void handle() throws InterruptedException {
        for (int i = 0; i < cpuIterations; i++) {
            if ((i & 0xFF) == 0) {
                sink = i; // keeps the JIT from removing the loop
            }
        }
        externalService.call();
    }

}
