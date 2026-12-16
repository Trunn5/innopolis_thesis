package com.innopolis.thesis.benchmark;

import com.innopolis.thesis.benchmark.harness.ComparisonAdapter;
import com.innopolis.thesis.benchmark.harness.ComparisonService;
import com.sun.management.OperatingSystemMXBean;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.LockSupport;
import java.util.zip.GZIPOutputStream;

/** One JVM per cell. All timestamps use the same monotonic clock. */
public final class ScaleMain {
    static final long SECOND = 1_000_000_000L;
    static final int SEEDS = 256;
    private static volatile int sink;

    private static void calibrate() {
        var bean = ManagementFactory.getThreadMXBean();
        if (!bean.isCurrentThreadCpuTimeSupported()) throw new UnsupportedOperationException();
        bean.setThreadCpuTimeEnabled(true);
        int n = 1_000_000;
        for (int i = 0; i < 50; i++) sink = ComparisonService.mix(i, n);
        for (int round = 0; round < 6; round++) {
            long[] times = new long[31];
            for (int i = 0; i < times.length; i++) {
                long t = bean.getCurrentThreadCpuTime();
                sink = ComparisonService.mix(i, n);
                times[i] = bean.getCurrentThreadCpuTime() - t;
            }
            Arrays.sort(times);
            long median = times[15];
            System.out.println(n + "," + median);
            if (round < 5) n = Math.toIntExact(n * 4_000_000L / median);
        }
    }

    private static final class Event {
        final int id;
        final long ready;
        long wake, inserted, observed;
        volatile long dispatched, queued;
        int depthIn, depthOut, depthQueued, depthSeen;
        volatile ComparisonService.Request request;
        String status = "unfinished";
        Throwable failure;
        Event(int id, long ready) { this.id = id; this.ready = ready; }
    }

    // Timestamp transitions while holding the same monitor as the depth change.
    private static final class Channel {
        final ArrayDeque<Event> queue = new ArrayDeque<>();
        boolean closed;
        int depth;
        synchronized void complete(Event e, Throwable error) {
            e.failure = error;
            queue.addLast(e);
            if (e.id >= 0) e.depthQueued = ++depth;
            e.queued = System.nanoTime();
            notifyAll();
        }
        synchronized void close() { closed = true; notifyAll(); }
        synchronized Event take(long until, boolean input) throws InterruptedException {
            while (queue.isEmpty() && !closed) {
                long remaining = until - System.nanoTime();
                if (remaining <= 0) return null;
                TimeUnit.NANOSECONDS.timedWait(this, remaining);
            }
            long now = System.nanoTime();
            if (now >= until || queue.isEmpty()) return null;
            var e = queue.removeFirst();
            if (input) {
                e.depthOut = --depth;
                e.dispatched = now;
            } else if (e.id >= 0) {
                e.depthSeen = --depth;
                e.observed = now;
            }
            return e;
        }
    }

    private final ComparisonService service;
    private final ComparisonAdapter adapter;
    private final Channel input = new Channel(), output = new Channel();
    private final int load, cap, work;
    private final boolean open, detail;
    private final Semaphore permits;
    private final List<Event> events = new ArrayList<>();
    private long driverCpu = -1;
    private volatile int accepted = -1;
    private volatile Throwable fault;
    private long start, stop, deadline;

    ScaleMain(ComparisonService service, ComparisonAdapter adapter, boolean open, int load,
              int cap, int work, boolean detail) {
        this.service = service;
        this.adapter = adapter;
        this.open = open;
        this.load = load;
        this.cap = cap;
        this.work = work;
        this.detail = detail;
        permits = new Semaphore(cap);
    }

    private void submit(Event e) {
        e.request = service.new Request(e.ready, e.id % SEEDS, work, detail);
        try {
            adapter.submit(e.request).whenComplete((v, error) -> output.complete(e, error));
        } catch (RuntimeException error) {
            output.complete(e, error);
        }
    }

    private void closedRequest(long ready) {
        var e = new Event(events.size(), ready);
        events.add(e);
        e.dispatched = System.nanoTime();
        submit(e);
    }

    static long offset(int id, int rate) { return id * SECOND / rate; }

    // A single ~100 ms park can wake several ms late on macOS. Never shift the schedule.
    private static void waitUntil(long target) {
        long left;
        while ((left = target - System.nanoTime()) > 0) {
            if (left > 450_000) LockSupport.parkNanos(Math.min(1_000_000L, left - 400_000));
            else Thread.onSpinWait();
        }
    }

    private void generate() {
        var bean = ManagementFactory.getThreadMXBean();
        boolean timed = bean.isCurrentThreadCpuTimeSupported() && bean.isThreadCpuTimeEnabled();
        waitUntil(start);
        long cpu = timed ? bean.getCurrentThreadCpuTime() : -1;
        int count = 0;
        try {
            for (var e : events) {
                long next = start + offset(e.id + 1, load);
                waitUntil(e.ready);
                e.wake = System.nanoTime();
                synchronized (input) {
                    if (System.nanoTime() >= next) {
                        e.status = "miss";
                    } else if (!permits.tryAcquire()) {
                        e.status = "reject";
                    } else {
                        if (input.queue.size() >= cap) throw new IllegalStateException("admission");
                        input.queue.addLast(e);
                        e.depthIn = ++input.depth;
                        e.inserted = System.nanoTime();
                        input.notifyAll();
                        count++;
                    }
                }
            }
        } catch (Throwable t) {
            fault = t;
        } finally {
            if (timed) driverCpu = bean.getCurrentThreadCpuTime() - cpu;
            accepted = count;
            input.close();
            output.complete(new Event(-1, 0), null);
        }
    }

    private void dispatch() {
        try {
            Event e;
            while ((e = input.take(deadline, true)) != null) submit(e);
        } catch (Throwable t) {
            fault = t;
            output.close();
        }
    }

    private void run(int seconds, Path file, int[] reference) throws Exception {
        var os = ManagementFactory.getPlatformMXBean(OperatingSystemMXBean.class);
        var threads = ManagementFactory.getThreadMXBean();
        service.resetPeak();
        threads.resetPeakThreadCount();
        int n = open ? Math.multiplyExact(load, seconds) : 0;
        start = System.nanoTime() + 100_000_000L;
        stop = start + seconds * SECOND;
        deadline = stop + 10 * SECOND;
        for (int i = 0; i < n; i++) events.add(new Event(i, start + offset(i, load)));
        if (file != null) System.out.println("WINDOW," + (System.currentTimeMillis() + (start-System.nanoTime())/1_000_000) + "," + seconds);
        Thread producer = null, dispatcher = null;
        if (open) {
            dispatcher = Thread.ofPlatform().daemon().name("scale-dispatch").start(this::dispatch);
            producer = Thread.ofPlatform().daemon().name("scale-feed").start(this::generate);
        }
        waitUntil(start);
        long cpu = os.getProcessCpuTime();
        if (!open) for (int i = 0; i < load; i++) closedRequest(start);
        int finished = 0;
        long last = stop;
        long windowCpu = -1;
        while (finished < (open ? (accepted < 0 ? Integer.MAX_VALUE : accepted) : events.size())) {
            Event e = output.take(windowCpu < 0 ? stop : deadline, false);
            if (e == null && windowCpu < 0) {
                windowCpu = os.getProcessCpuTime() - cpu;
                if (fault != null) break;
                continue;
            }
            if (e == null) break;
            if (e.id < 0) continue;
            last = Math.max(last, e.observed);
            e.status = e.failure == null ? "ok" : "error";
            finished++;
            if (open) permits.release();
            else if (e.observed < stop) closedRequest(e.observed);
        }
        waitUntil(stop);
        long used = os.getProcessCpuTime() - cpu;
        if (windowCpu < 0) windowCpu = used;
        int peak = threads.getPeakThreadCount();
        if (open) {
            producer.join(1000);
            dispatcher.join(1000);
            if (producer.isAlive()) throw new IllegalStateException("driver stuck");
        }
        if (fault != null) throw new IllegalStateException("driver", fault);
        boolean drained = finished == (open ? accepted : events.size());
        if (drained && (service.active() != 0 || permits.availablePermits() != cap))
            throw new IllegalStateException("leaked permits");
        if (file != null) {
            write(file, reference);
            System.out.println("END," + ((drained ? last : deadline) - start) + "," + used + "," + peak + "," + service.resetPeak() + "," + windowCpu + "," + driverCpu);
            if (!drained) System.exit(3);
        } else if (!drained) throw new TimeoutException("warmup");
    }

    private long rel(long t) { return t == 0 || t >= deadline ? -1 : t - start; }

    private void write(Path file, int[] reference) throws IOException {
        try (var w = new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(file))))) {
            w.write("id,status,plan,wake,in,out,start,computed,submit,fifo,admit,release,publish,queue,seen,depth_in,depth_out,depth_queue,depth_seen,error\n");
            for (Event e : events) {
                var r = e.request;
                if (e.status.equals("ok") && r.checksum != reference[e.id % SEEDS])
                    throw new IllegalStateException("checksum " + e.id);
                w.write(e.id + "," + e.status + "," + rel(e.ready) + "," + rel(e.wake) + "," +
                        rel(e.inserted) + "," + rel(e.dispatched) + ",");
                if (r == null) w.write("-1,-1,-1,-1,-1,-1,-1,");
                else w.write(rel(r.started) + "," + rel(r.computed) + "," + rel(r.submitted) + "," +
                        rel(r.fifo) + "," + rel(r.admitted) + "," + rel(r.released) + "," + rel(r.published) + ",");
                w.write(rel(e.queued) + "," + rel(e.observed) + "," +
                        e.depthIn + "," + e.depthOut + "," + e.depthQueued + "," + e.depthSeen + "," +
                        (e.queued >= deadline || e.failure == null ? "" : e.failure.getClass().getName()) + "\n");
            }
        }
    }

    public static void main(String[] args) throws Exception {
        if (args[0].equals("calibrate")) { calibrate(); return; }
        if (args[0].equals("reference")) {
            int work = Integer.parseInt(args[1]);
            for (int i = 0; i < SEEDS; i++) System.out.println(ComparisonService.mix(i, work));
            return;
        }
        if (args.length != 12 || !Set.of("O", "C").contains(args[0])
                || !Set.of("sync", "async").contains(args[2])
                || !Set.of("full", "light").contains(args[9])) throw new IllegalArgumentException("cell");
        boolean open = args[0].equals("O");
        String model = args[1];
        boolean async = args[2].equals("async");
        int load = Integer.parseInt(args[3]), workers = Integer.parseInt(args[4]);
        int cap = Integer.parseInt(args[5]), work = Integer.parseInt(args[6]);
        int warm = Integer.parseInt(args[7]), measure = Integer.parseInt(args[8]);
        boolean detail = args[9].equals("full");
        int[] ref = Files.readAllLines(Path.of(args[10])).stream().mapToInt(Integer::parseInt).toArray();
        if (load < 1 || workers < 1 || cap < 1 || work < 1 || warm < 1 || measure < 1 || ref.length != SEEDS)
            throw new IllegalArgumentException();
        try (var service = new ComparisonService(64, model.equals("probe") ? 0 : 20);
             var adapter = ComparisonMain.adapter(model.equals("probe") ? "java" : model, async, workers)) {
            new ScaleMain(service, adapter, open, load, cap, work, detail).run(warm, null, ref);
            new ScaleMain(service, adapter, open, load, cap, work, detail).run(measure, Path.of(args[11]), ref);
        }
    }
}
