# Chapter 1. Introduction

## 1.1 Context

A JVM backend serves many requests at once. A request may spend time on the CPU, blocked on another service, or both. The concurrency model is how that work is placed on threads. The model determines which resource is exhausted first — the thread pool, the cap on simultaneous calls to a dependency, or memory (every request in flight holds a stack or a continuation) — and where in the service an explicit limit has to be set.

A team migrating a Java service can remove a thread pool that has been protecting a database by accident. Swift reports a case where this change increased tail latency until a separate semaphore limited database access [16]. The Java 21 guide explains how to place such a limit [3]. A team still needs to decide whether its own queue forms before or at the dependency. If the application exhausts its workers while permits sit idle, a different waiting strategy may help. If the dependency is already full, the same change could simply move the queue. This distinction motivates measuring occupied permits alongside throughput and tail latency.

## 1.2 Problem

Published comparisons differ in both scheduling and programming interface. For example, comparing Java virtual threads with Kotlin coroutines can also change the number of workers available to perform blocking calls. This makes it difficult to tell whether an observed speedup comes from the interface, the concurrency budget or the way the adapter waits. Chapter 2 examines which of these factors earlier studies could distinguish.

The practical problem is the choice of a model. A team choosing among the five models needs to know whether the advantage of a model on I/O survives when a dependency is capped, how throughput varies on CPU-bound work, and whether a fan-out timeout run shows evidence of a child cancellation attempt. A throughput ranking can therefore suggest a migration even when the dependency would impose the same limit after the change.

## 1.3 Object and subject

The object of the study is a JVM backend that processes requests in parallel. The subject is how five concurrency models differ across the same set of measured properties when the request logic is the same.

The models are:

1. A bounded pool of platform threads, with blocking code.
2. Virtual threads (Java 21) and the same blocking code.
3. Scala `Future` on an `ExecutionContext` backed by a thread pool.
4. ZIO fibers on a worker pool.
5. Kotlin coroutines on a dispatcher backed by a thread pool.

The benchmark suite uses the same logical request specification: a CPU loop and a wait on an in-process stub of an external service in the sequential capacity cells; a separate fan-out request and timeout edge path exercise cancellation. The stub has a fixed delay, a cap on simultaneous calls, and a count of occupied slots. The study compares models, not business algorithms.

All five adapters make direct blocking calls in the blocking scenarios. We deliberately assign the same bounded worker budget to platform threads, Scala Future, ZIO and Kotlin, even where a production application might isolate blocking work. Virtual threads make the same calls without that pool. In a separate asynchronous control, a shared stub executor performs the calls and each adapter waits for completion using its own API.

## 1.4 Properties

The models are compared on five groups of properties.

- **Resources and limits.** Which resource limits concurrency first, the worker pool, the dependency or the client population? How many platform threads does the JVM report?
- **Behavior under load.** Throughput and queue-inclusive latency at the 95th and 99th percentiles in fixed closed-loop cells. This is not an open-loop overload or offered-rate experiment.
- **Cancellation.** Evidence of at least one child cancellation attempt per timeout run and the peak occupancy sampled immediately before attempts. The snapshot is not a measurement of eventual slot release.
- **Waiting.** Which adapters retain a bounded worker during a direct call or while waiting for an asynchronous result?
- **Implementation choices.** Where does each adapter enforce concurrency limits and how does it request cancellation? The comparison uses the implementation and documentation.

The primary measured properties are throughput, p95/p99 latency, completion and timeout counts, JVM-wide platform-thread observations, occupied-slot observations, and external wait. CPU/heap profiling, controlled child failure, post-quiescence slot release, and open-loop goodput are not measured.

## 1.5 Goal and question

The goal is to determine the advantages, the limitations, and the boundaries of applicability of the five models for JVM backend services, and to turn them into recommendations for choosing a model.

The tasks are:

1. Fix the property list and describe the five models.
2. Build a benchmark with a stub that controls delay, the concurrency cap, and occupied slots.
3. Run five closed-loop capacity scenarios: CPU-only, I/O below the worker limit, non-blocking I/O, a pool-bound dependency path, and a stub-bound dependency path.
4. Run separate fan-out and timeout experiments to detect cancellation attempts, reporting their limits explicitly.
5. Aggregate repeated runs with median, IQR, and bootstrap confidence intervals, then produce a model-by-property table and bounded recommendations.

The main research question is:

> **RQ0.** How should a JVM backend team choose a concurrency model and place limits when workers or downstream capacity constrain throughput?

The supporting questions make the traceability from experiment to conclusion explicit:

1. **RQ1 — first bound.** How do the worker pool, dependency cap and closed-loop client population constrain concurrent calls?
2. **RQ2 — throughput and system-level threads.** How do the five models differ in throughput and observed JVM-wide platform-thread count across CPU, blocking-I/O, and non-blocking-I/O paths? CPU and heap profiling are outside this question.
3. **RQ3 — tail latency.** With a fixed population of closed-loop clients, how do pool-bound and stub-bound cells differ in p95/p99 latency across models?
4. **RQ4 — timeout propagation.** In the original forced-timeout runs, is there evidence of an attempt to cancel an unfinished child in each run, and how many slots are occupied just before attempts? How do reported outcomes compare with a common time cutoff?
5. **RQ5 — capacity sanity check.** How closely do the measured rates approach the service bounds implied by delay and available concurrency?

The working hypothesis is that a blocking call occupies a worker for the duration of the wait. When the pool is smaller than both the client population and the dependency cap, the four bounded implementations should therefore leave slots idle. Virtual threads should allow concurrent calls up to the smaller of the client population and the dependency cap. When the dependency has fewer slots than there are workers and clients, all five implementations should approach similar throughput. In the asynchronous control, Scala, ZIO and Kotlin should sustain more simultaneous calls than the blocking platform baseline. Peak slot counts and throughput provide complementary checks of these predictions.

## 1.6 Contribution and scope

The study connects each recommendation to a measured configuration. It uses occupancy, acquisition delay and configured concurrency limits to distinguish a worker shortage from a saturated dependency and examines the cancellation path separately. Follow-up experiments vary the worker budget at fixed service limits, count completions inside a longer window and trace the slowest Scala requests. We also compare matched input settings across all five models, including sequential and parallel calls under different deadline budgets.

The work stays on one JVM. The dependency is an in-process stub, not a network service. All capacity scenarios use a closed-loop load: each of a fixed number of clients sends the next request only after the previous one ends. Consequently, this thesis does not claim an open-loop overload curve, offered-rate goodput, or an absence of coordinated omission. Distributed actors, reactive streams (Project Reactor), retry policy, adaptive concurrency limits, cache-level effects, multi-node runs, production traces, heap/CPU profiling, and a survey of HTTP or JDBC clients are out of scope. Pinning of a virtual thread inside `synchronized` or native code is also out of scope.

## 1.7 Structure

Chapter 2 reviews the five models and the literature on saturation. Chapter 3 fixes the shared request, the stub, the closed-loop scenarios, the metrics, and the reproducibility protocol. Chapter 4 presents the aggregated results. Chapter 5 discusses interpretation, practical significance, and threats to validity. Chapter 6 concludes with the contribution, limitations, and future work.

---

# Chapter 2. Literature Review

This chapter reviews the five concurrency models and the literature needed to explain their saturation behavior. It moves from the execution models, through general limits and queueing, to prior comparisons and the gap addressed by the benchmark. The review is a structured non-systematic review: it organizes and synthesizes relevant sources, but does not claim the exhaustive protocol or flow diagram of a systematic literature review.

The search started from documentation and canonical sources for the five models and concurrency in general, including Java virtual threads, Scala `Future`, ZIO, Kotlin coroutines, Goetz et al., and Little's law. I followed references from these seed sources and used OpenAlex, Crossref, and arXiv to find comparative studies and benchmark reports. I included sources that described or measured scheduling, blocking and non-blocking waiting, saturation, tail latency, dependency limits, overload, or cancellation on JVM-related systems. I excluded sources that only ranked unrelated frameworks, used a different workload without enough methodological detail, or did not bear on the property list. The process is non-SLR and the search was stopped when additional sources did not add a new model, limit, or cancellation result.

I use language documentation for API semantics and research papers for
comparisons within their reported workloads. Practitioner reports and
maintainer notes motivate failure cases. They carry less evidential weight
because deployments, sampling methods and workloads differ. The numerical
conclusions in Chapter 4 come from the experiments reported here.

## 2.1 The five models

Goetz et al. treat threads and thread pools as the basic tools of concurrent Java [1]. A fixed pool is both a scheduler and a limit: when every worker is blocked in I/O, further tasks queue and latency grows even if the dependency could accept more calls.

JEP 444 defines a virtual thread as a JVM thread that can unmount from its carrier during blocking I/O [2]. Many blocked requests then occupy few OS threads, so one would expect the dependency cap or memory, not the pool, to be exhausted first; the JEP does not measure this. The Java 21 guide puts the limit in a `Semaphore` around the call to the capped service, and says that virtual threads should not be pooled for this purpose [3]. `StructuredTaskScope` cancels unfinished subtasks when the scope ends, but it was a preview API in JDK 21 [4], so the Java baseline in this thesis is plain blocking code, with cancellation by thread interruption. These texts state the rule. They do not measure what happens at the cap, and they do not cover other models.

In Scala, a `Future` runs on the pool chosen by its `ExecutionContext`, does not limit how many tasks are submitted (the pool size limits only how many run at once), and a blocking call inside it holds a pool thread [5]. ZIO schedules fibers on a worker pool, has a separate path for blocking work, and treats interruption as part of the fiber [6, 33]. In Kotlin, a suspend function frees its thread at a suspension point, dispatchers place coroutines on pools, and `coroutineScope` cancels the children together with the parent [7, 34], a rule discussed by Elizarov in 2018 [8]. A blocking call on a limited dispatcher still holds a thread. The documentation of these three describes the programming model. It does not separate the worker-pool size from an external cap, and it does not say whether a slot is released after cancellation.

## 2.2 Saturation and where the limit goes

Kleppmann describes how queueing delay and head-of-line blocking dominate the high percentiles of response time [9]. Dean and Barroso show that for a request that waits on several components these percentiles decide what the user sees [10]. Little’s law links the average number of requests in a system to their arrival rate and the time each spends there, \(L = \lambda W\) [11]. For a stub with \(N\) slots and delay \(D\), every call holds a slot for \(D\), so \(N\) slots serve at most \(N/D\) calls per unit of time, and reach that rate only if callers keep all slots busy. The SRE book lists saturation among the signals to watch [12]. Other sources say where a limit goes. The HikariCP note argues that once the database is the bottleneck, a larger connection pool adds contention, not throughput [13]. Nygard lists bulkheads, timeouts, back pressure, and load shedding as patterns that bound work [14]. Netflix computes the limit of in-flight requests at run time and publishes a Java library [15]. All of them show that a limit must exist and why. None says which of the five models reaches the limit of the stub and which is stopped earlier by its own pool, and none checks the number of occupied slots at a cancellation attempt.

Two reports measure the placement on Java threads. Swift describes a database test in which a fixed pool of 40 platform threads limited concurrency by accident. Replacing it with virtual threads removed the limit and raised tail latency by an order of magnitude; a `Semaphore` with 20 permits brought the 99.999th percentile from over 10 s to 200 ms [16]. Popov runs Spring Boot with virtual threads against a stub with a 200 ms delay and a cap of 1000 calls, and compares a limit at the server, in the application, and at the stub only. At 3x of capacity the server-level limit keeps 88% of peak goodput, the application-level limit about 70%, and with only the stub limit goodput collapses between 1.25x and 1.5x [17]. A client timeout can also leave work running on the server. Both reports cover Java threads only. For virtual threads the placement is therefore partly answered; for `Future`, ZIO, and Kotlin on a blocking call it is not.

## 2.3 Prior comparisons and the gap

Most quantitative comparisons identified here cover two or three approaches. Broader reports often compare code or API semantics. Several sources are theses, blog posts, or mailing-list reports, so they are used as reported observations. Some academic sources were assessed from abstracts alone. The search record does not identify each such item or the final search date. This limits both the assessment of methods and the reproducibility of the review.

**Java threads.** Lasić et al. compare platform and virtual threads in database-backed servers [18]. Pandita finds equal throughput on CPU-bound work and higher throughput for virtual threads on I/O-bound work [19]. Gustafsson and Nederlund Persson add reactive streams and limited and unlimited platform pools; virtual threads give lower latency and reactive streams lower memory use [20]. Hu is the closest. In SPECjbb2015 on JDK 25 virtual threads have lower peak throughput, and bounding their number raises the throughput metrics by about 16–20% [21]. This supports the claim that an explicit bound matters, but the study covers only the two thread types and no capped dependency.

**Virtual threads and Kotlin coroutines.** Beronić et al. compare platform threads, virtual threads, and coroutines on structured-concurrency constructs [22]. Grabowiec et al. report that coroutines and a thread pool performed best in their Kotlin I/O tests [23]. Mohammed compares virtual threads and coroutines on four JVMs: virtual threads scale better on I/O, coroutines have lower overhead on CPU work [24].

**Effect systems.** Spiewak shows that the ZIO and Cats Effect microbenchmarks each stress a narrow artificial workload [25]. VirtusLab compares `Future`, Cats Effect, ZIO, Kyo, Gears, and Ox on a crawler task with a parallelism limit and cancellation on failure, as a code comparison without measurement [26]. A blog post tabulates platform threads, virtual threads, ZIO fibres, and Kotlin coroutines, including interruption, with approximate figures [27]. It is the nearest published property table, but it has no `Future`, no dependency cap, and no measured cancellation. I found no peer-reviewed comparison of ZIO or Cats Effect across these capacity regimes in the material reviewed.

**Cancellation.** Ward’s 2024 talk notes compare racing, loser cancellation, and resource closing in ZIO, Kyo, Ox, Java with Loom, and Rust, and record that loser cancellation was not validated in one scenario [28]. AsyncLeakBench collects 902 fixed asynchronous resource leaks in Java projects, with categories triggered by cancellation and timeouts, and reports that detectors handle those triggers poorly [29]. This shows that a resource can stay held after cancellation, but not for a slot in a concurrency limit.

Boshchenko and Mashikhina at Volgograd State University compare Java platform and virtual threads for computation and I/O [32]. Their echo-server example concerns many connections that exchange data infrequently. A backend waiting for a database faces a different constraint. Every active query consumes a scarce slot, even if its caller releases a carrier. The contrast with Swift’s database case [16] motivates a test that holds the client population fixed and records how many calls actually enter the dependency.

**Benchmark suites.** Renaissance, the peer-reviewed suite of concurrent JVM workloads, was built to evaluate compilers and VMs [30]. Its workloads include Scala `Future`, Akka, Rx, Finagle, and Ktor, and it has no capped dependency, no request-level tail latency, and no cancellation scenario [31]. It also advises that a few repetitions give only a quick look and a thorough evaluation needs many more [31]; the five repetitions here consequently support a descriptive comparison.

**What is not covered.** In the sources found, no single study combines:

1. all five models of this thesis, with `Future` and ZIO next to Java threads and Kotlin;
2. the same request in every model, with a call to an external dependency that has its own cap;
3. contrasting configurations in which either workers or dependency slots constrain blocking calls;
4. fan-out timeout attempts and a snapshot of occupied slots immediately before cancellation.

## 2.4 Conclusion

The literature provides the concepts needed for the benchmark: bounded pools create queueing, virtual threads can separate blocking waits from carrier-thread occupancy, dependency caps impose an independent service limit, and tail latency reveals saturation. In the sources reviewed, I found no comparison combining all five models with one request workflow, contrasting ratios of worker capacity to dependency slots, and a bounded observation of fan-out timeout propagation. The benchmark therefore focuses on four observable gaps: which resource saturates first, how p95 and p99 vary across queueing regimes, whether models reach the dependency cap under blocking and non-blocking waits, and what occupancy immediately before cancellation attempts can reveal. These gaps motivate the scenarios and metrics in the next chapters.

## References

1. Goetz, B., Peierls, T., Bloch, J., Bowbeer, J., Holmes, D., & Lea, D. (2006). *Java Concurrency in Practice*. Addison-Wesley.

2. OpenJDK. (2023). *JEP 444: Virtual Threads*. https://openjdk.org/jeps/444

3. Oracle Corporation. *Virtual Threads*. Java SE 21. https://docs.oracle.com/en/java/javase/21/core/virtual-threads.html

4. OpenJDK. (2023). *JEP 453: Structured Concurrency (Preview)*. https://openjdk.org/jeps/453

5. Odersky, M., Spoon, L., Venners, B., & Sommers, F. (2021). *Programming in Scala* (5th ed.). Artima Press.

6. ZIO Contributors. *ZIO Documentation*. https://zio.dev/reference/core/runtime/

7. JetBrains. *Coroutines guide*. Kotlin. https://kotlinlang.org/docs/coroutines-guide.html

8. Elizarov, R. (2018, September 12). Structured concurrency. *Medium*. https://elizarov.medium.com/structured-concurrency-722d765aa952

9. Kleppmann, M. (2017). *Designing Data-Intensive Applications*. O’Reilly Media.

10. Dean, J., & Barroso, L. A. (2013). The tail at scale. *Communications of the ACM, 56*(2), 74–80. https://doi.org/10.1145/2408776.2408794

11. Little, J. D. C. (1961). A proof for the queuing formula: \(L = \lambda W\). *Operations Research, 9*(3), 383–387. https://doi.org/10.1287/opre.9.3.383

12. Beyer, B., Jones, C., Petoff, J., & Murphy, N. R. (Eds.). (2016). *Site Reliability Engineering*. O’Reilly Media.

13. HikariCP. *About Pool Sizing*. https://github.com/brettwooldridge/HikariCP/wiki/About-Pool-Sizing

14. Nygard, M. T. (2018). *Release It! Design and Deploy Production-Ready Software* (2nd ed.). Pragmatic Bookshelf. ISBN 978-1-68050-239-8.

15. Landau, E., Thurston, W., & Bozarth, T. (2018, March 23). Performance under load: Adaptive concurrency limits @ Netflix. *Netflix Technology Blog*. https://netflixtechblog.medium.com/performance-under-load-3e6fa9a60581 (library: https://github.com/Netflix/concurrency-limits)

16. Swift, M. (2024, July 6). Experience using virtual threads in EA 23-loom+4-102. *loom-dev* mailing list, OpenJDK. https://mail.openjdk.org/pipermail/loom-dev/2024-July/006881.html

17. Popov, A. (2026, September 4). Spring Boot under overload: Verify load shedding strategies. *Popov R&D*. https://blog.popov-rnd.com/posts/spring-boot-under-overload/

18. Lasić, L., Beronić, D., Mihaljević, B., & Radovan, A. (2024). Assessing the efficiency of Java virtual threads in database-driven server applications. In *Proc. 47th MIPRO ICT and Electronics Convention* (pp. 2045–2050). IEEE. https://doi.org/10.1109/MIPRO60963.2024.10569754

19. Pandita, V. (2024). *Benchmarking the performance of Java virtual threads in high-throughput workloads* (MSc research project). National College of Ireland. https://norma.ncirl.ie/8134/1/visheshpandita.pdf

20. Gustafsson, E., & Nederlund Persson, O. (2024). *Comparison of concurrency technologies in Java: Structured testing in a high load environment* (Master’s thesis, LU-CS-EX 2024-31). Lund University. https://lup.lub.lu.se/luur/download?fileOId=9166687&func=downloadFile&recordOId=9166685

21. Hu, Z. (2026). *Platform threads versus virtual threads in SPECjbb2015: An empirical study on OpenJDK 25* (Master’s degree project). Uppsala University. https://uu.diva-portal.org/smash/get/diva2:2084789/FULLTEXT01.pdf

22. Beronić, D., Modrić, L., Mihaljević, B., & Radovan, A. (2022). Comparison of structured concurrency constructs in Java and Kotlin – virtual threads and coroutines. In *Proc. 45th MIPRO ICT and Electronics Convention* (pp. 1466–1471). IEEE. https://doi.org/10.23919/MIPRO55190.2022.9803765

23. Grabowiec, M., Wiktor, S., & Smołka, J. (2024). Performance analysis of coroutines and other concurrency techniques in Kotlin language for I/O operations. *Journal of Computer Sciences Institute, 33*, 306–312. https://doi.org/10.35784/jcsi.6353

24. Mohammed, I. (2026). *A comparative study of virtual threads and coroutines in Kotlin across different JVM implementations* (degree project, in Swedish). DiVA, urn:nbn:se:kth:diva-388719. http://urn.kb.se/resolve?urn=urn%3Anbn%3Ase%3Akth%3Adiva-388719

25. Spiewak, D. (2021, July 30). *Understanding comparative benchmarks* (Cats Effect 3 and ZIO 2). https://gist.github.com/djspiewak/f4cfc08e0827088f17032e0e9099d292

26. VirtusLab. (2026, April 17). Comparing effect systems in Scala: The problem and Future. https://virtuslab.com/blog/scala/comparing-effect-systems-in-scala

27. sps23. (2026, May 25; updated 2026, August 29). ZIO fibres vs Java virtual threads vs Kotlin coroutines. *Java for Scala Developers*. https://javaforscaladevs.com/blog/2026/05/25/zio-fibres-vs-virtual-threads-vs-coroutines/

28. Ward, J. (2024). *Comparing approaches to structured concurrency* (LambdaConf 2024 talk notes, EasyRacer project). https://jamesward.github.io/easyracer/lambdaconf_2024.html

29. Kim, J., Heo, J., Choi, D., & Lee, E. (2026). AsyncLeakBench: A curated benchmark of asynchronous resource leaks in open-source Java projects. *Proceedings of the ACM on Software Engineering, 3*(ISSTA), 4519–4541. https://doi.org/10.1145/3832288

30. Prokopec, A., Rosà, A., Leopoldseder, D., Duboscq, G., Tůma, P., Studener, M., Bulej, L., Zheng, Y., Villazón, A., Simon, D., Würthinger, T., & Binder, W. (2019). Renaissance: Benchmarking suite for parallel applications on the JVM. In *Proc. 40th ACM SIGPLAN Conference on Programming Language Design and Implementation (PLDI ’19)* (pp. 31–47). ACM. https://doi.org/10.1145/3314221.3314637

31. Renaissance Benchmark Suite. *README*, version 0.16.2. https://github.com/renaissance-benchmarks/renaissance/blob/v0.16.2/README.md

32. Boshchenko, D. A., & Mashikhina, T. P. (2026). The performance of virtual threads compared to traditional Java threads. *International Journal of Humanities and Natural Sciences*, 5-1, 263–267. https://doi.org/10.24412/2500-1000-2026-5-1-263-267

33. ZIO Contributors. *Interrupting Fibers*. https://zio.dev/reference/fiber/interruption/triggering-interruption/ (accessed 2026-12-15).

34. JetBrains. *Cancellation and Timeouts*. https://kotlinlang.org/docs/cancellation-and-timeouts.html (accessed 2026-12-15).
