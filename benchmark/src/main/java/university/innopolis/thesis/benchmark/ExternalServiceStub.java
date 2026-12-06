package university.innopolis.thesis.benchmark;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** Stub external API: fixed delay, at most {@code limit} calls at once. */
public class ExternalServiceStub implements ExternalService {
    private final long delayMs;
    private final Semaphore slots;

    public ExternalServiceStub(int delayMs, int limit) {
        this.delayMs = delayMs;
        this.slots = new Semaphore(limit, true);
    }

    @Override
    public void call() throws InterruptedException {
        slots.acquire();
        try {
            TimeUnit.MILLISECONDS.sleep(delayMs);
        } finally {
            slots.release();
        }
    }
}
