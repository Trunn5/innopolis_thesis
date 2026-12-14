# Variant B. Comparing JVM request implementations

## Question and scope

With 32 closed-loop clients, which implementations sustain comparable throughput and p99, and what process resources do they use? Separate two API contracts. Compare implementations within a contract. Switching contracts also changes the service mechanism. Do not rank languages or attribute cross-contract differences to a scheduler alone.

Each request performs the same CPU loop (100 iterations) and one 20 ms simulated call. Use 64 service slots (spare) and 4 (saturated). Compare these paths under both limits.

- Synchronous API. A fixed Java pool of 8 is the constrained control. A pool of 32 is the tuned platform implementation. Use a virtual thread per request, a Scala Future on a dedicated blocking executor of 32, ZIO.attemptBlocking and Kotlin withContext(Dispatchers.IO). At most 32 clients can be active. A common fair semaphore bounds service admission.
- Asynchronous API. Java CompletionStage composition, a virtual thread waiting on the completion, Scala Future bridging, ZIO.fromCompletionStage and Kotlin cancellable suspension share a FIFO service with scheduled completion and no sleeping thread per call. Identify Java composition as a separate strategy from blocking a platform worker. Use 8 application workers where configurable. Record exceptions and runtime defaults. Keep the existing worker-backed simulator as historical evidence only.

## Predictions and decisions before measurement

For each service cap and contract use the tuned Java platform path (composition for async) as reference. Report per-run throughput, p99, peak active calls, process CPU time per success, peak RSS and platform threads including runtime and simulator. Count the client loop and completion scheduling in latency. Distinguish application dispatch, service admission and completion observation. Measure service duration to detect timer slippage. Total process costs are descriptive, not isolated scheduler costs.

Predict a throughput ratio above 2 for tuned vs constrained Java at 64 slots, within 0.90–1.10 at four. Predict at least 28 concurrent calls at peak for each unconstrained implementation with spare capacity and four under saturation. Compare throughput ratios to the same 10% band and p99 ratios to 0.80–1.20 as exploratory engineering tolerances, not equivalence tests. A median outside a band contradicts that similarity prediction. Report dispersion and inconsistent repeats. No universal SLO is assumed.

## Execution

Use one local JDK 21 JVM at a time, identical heap flags and visible processor count, same host. These controls do not enforce physical CPU or RSS quotas. Randomize all cells within each of five seeded blocks, one fresh JVM per cell. Warm up 2 s, drain, then submit for 5 s and drain. Divide completions by actual elapsed time including drain. Use nearest-rank p99 within each run. Report medians and IQRs over runs and paired ratios within blocks. Reject failed or incomplete runs, retain diagnostics, disclose retries. No retries by performance. Pilot smoke checks stay separate. No deadline or fan-out in this comparison. Test cancellation and slot release separately without inferring production cancellation latency.

## Measurement rules fixed after review

One coordinator issues the first wave at a common start and timestamps each next request at observation of its predecessor, before resubmission. Record dispatch to CPU start, CPU start to service submission, submission to admission, slot holding, release to publication, and publication to observation. Release and advance the FIFO before notifying through a separate two-thread publisher. No application continuation on the single timer. Synchronous return is published on the caller. Use the same coordinator queue for all adapters.

Scala runs the blocking request on 32 dedicated threads and async on 8. ZIO and Kotlin have 8 application workers and use their runtime blocking pools for synchronous I/O. Java uses fixed pools as above, async continuation on the same 8 workers. Virtual tasks use the default scheduler. Use -XX:ActiveProcessorCount=8 and -Xms128m -Xmx512m. Measure process CPU delta across measurement and drain, JVM platform-thread peak via resetPeakThreadCount, lifetime process peak RSS including startup, and mean active slots from total holding time divided by elapsed time. Inspect p99 for completions inside seconds 1–4 alongside full-window p99. Report the first completion thread paths in the pilot.

Seed 20261216. Use medians of five paired ratios. Publish every pair. Exclude the deliberately constrained 8-worker Java path with spare slots from similarity predictions. A missing member invalidates its pair. Stop on failure and preserve the partial directory. Fix technical faults and start a fresh series, reporting the failure. No performance filtering. CPU, memory, queue times and internal-window p99 are diagnostics. No claim of fixed resource quotas or steady-state equivalence.

Pilot 1 exercised all 22 cells. Before the final series, replace the discardable CPU sink with a 100-step integer mix seeded by request readiness and verified after measurement. Record the adapter completion thread as well as the publication thread. The cancellation tests cover the service only. Pilot 2 repeats the smoke test with this instrumentation. Neither pilot contributes to estimates.

## Replay from the benchmark directory

Use JDK 21 (JAVA_HOME), Python 3.10+ and a POSIX host. The RSS conversion uses bytes on macOS and KiB on Linux. Use a clean benchmark checkout and a new directory for each series.

```bash
./gradlew :harness:test :runner:installDist
python3 -B scripts/test_compare_summary.py
python3 -B scripts/compare.py results/pilot --pilot
python3 -B scripts/compare.py results/paired
python3 -B scripts/compare_summary.py results/paired
```

The measured series is under [evidence/paired](../evidence/paired/). Run `python3 -B scripts/compare_summary.py evidence/paired` to rebuild its summaries without running Java. The validator rejects missing, displaced or duplicated cells, invalid rates, inconsistent occupancy and timer misuse. IQR uses inclusive linear quartiles. In pairs.csv, b1 through b5 are ratios in execution blocks. The numerator and denominator columns specify direction. A passing median can coexist with individual ratios outside the band.

In runs.csv all stage times are means in milliseconds. The inner p99 uses the same full request latency as p99 for the subset observed inside the window. CPU is process microseconds per success. Peak threads are JVM-wide platform threads. The four thread names describe the first observed completion in a run. Scala's conversion to a Java future can involve the common pool. See manifest.json for the ordered plan and jar checksums. Jar hashes identify measured binaries and can change on recompilation.
