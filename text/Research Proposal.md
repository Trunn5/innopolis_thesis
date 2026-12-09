# Research Proposal

**Working title:** Comparative Analysis of Concurrency Models for JVM-based Backend Services

---

## 1. Introduction and Research Problem

JVM backend services handle many requests at once. The **concurrency model** (how parallel work is organized) affects **which resource runs out first**—OS threads, slots on an external API, memory—and **where in the architecture** explicit bounds on parallel work must be set.

All experiments use **one and the same request logic**: CPU work; waiting on a **stub external service** (controlled delay and concurrency cap); a request with **parallel outbound calls** to that service; **cancellation** of the request on timeout. The study compares **models**, not different business algorithms.

**Broad topic:** comparative analysis of JVM concurrency models for backend services. **Concrete focus:** a **property list** used for comparison and **benchmark load scenarios**. The outcome is a **summary table and architecture recommendations**, not a ranking of the “fastest library.”

**Five models** on the shared workflow:

1. Bounded **platform thread pool** and **blocking** code (classic Java service).
2. **Virtual threads** (JDK 21+) and blocking code.
3. Scala **`Future`** / **`ExecutionContext`** over a thread pool.
4. **ZIO** fibers on a small worker pool.
5. **Kotlin coroutines** with a dispatcher over threads.

Public work often reports throughput for one scenario. Teams also need **limits**, **tail latency**, and **cancellation** (whether a timeout reaches child calls). Many benchmarks **confound** scheduling substrate (platform vs. virtual threads) and abstraction (blocking vs. fiber/coroutine runtime).

**Research problem.** A team building a JVM backend has no systematic basis for **choosing** among the five models. Public comparisons cover two or three models on one or two workloads and report throughput; they do not say under which workload characteristics (CPU vs. I/O, blocking vs. non-blocking clients, capped dependencies, and fan-out with cancellation) each model keeps its advantage, and where it loses it. The thesis describes how the five models differ on a **property list** that matters for backend design: first bottleneck, tail latency, waiting semantics, and cancellation. The recommendations are bounded by the closed-loop, single-JVM experiment.

**Property list for comparison:**

- **Resources and limits:** first limiting resource (model worker pool vs. external cap); JVM-wide platform-thread observations; CPU/heap overhead and sustainable-capacity curves are outside the measured scope.
- **Behavior under load:** throughput and typical/tail latency (p95/p99) at fixed in-flight concurrency; capacity measurements are kept distinct from open-loop overload.
- **Cancellation and request lifetime:** whether timeout reaches parallel outbound handles and what the immediate occupied-slot snapshot shows; post-quiescence release is not measured.
- **Waiting on external services:** blocking wait vs. explicit non-blocking wait (e.g. ZIO); risk of blocking an async runtime’s worker pool.
- **Errors and engineering:** behavior when one of several parallel calls fails; where parallelism limits are configured; effort to implement the same logic on all five models.

**Measured vs. discussed.** Experiments cover throughput, tail latency, platform-thread observations, occupied slots, and timeout propagation in a closed-loop harness. CPU/heap profiling, controlled child failure, post-quiescence slot release, and open-loop overload are labelled *not in scope* rather than presented as measured results.

---

## 2. Research Questions

**Primary research question (RQ0):**

> What are the trade-offs between JVM concurrency models, and under which workload characteristics and architectural requirements is each model preferable for backend services?

RQ1–RQ5 are supporting questions; together they answer RQ0.

**Supporting questions:**

- **RQ1:** When the request workflow is I/O-bound, how do platform thread pools and virtual threads differ in which resource saturates first (thread pool vs. external dependency concurrency limit) for varying ratios of pool size to dependency limit?
- **RQ2:** How do the five models differ in throughput and observed JVM-wide platform-thread count across CPU, blocking-I/O, and non-blocking-I/O paths? CPU and heap profiling are outside this question.
- **RQ3:** At fixed closed-loop in-flight concurrency, how do the models differ in p95/p99 latency in pool-bound and stub-bound scenarios?
- **RQ4:** For a fan-out request with parallel outbound calls, do the adapters propagate a timeout to unfinished child handles, and what can the immediate slot snapshot say without a quiescence measurement?
- **RQ5:** Can a simple service-capacity bound explain the direction of the observed pool-bound and stub-bound regimes?

**Hypotheses (to be tested, not assumed):**

- H1: With a small platform thread pool and a large dependency limit, the thread pool limits throughput before the dependency does; virtual threads shift the bottleneck to the dependency.
- H2: With CPU-only work, throughput is expected to be of the same order across models; this thesis does not claim CPU/heap overhead separation.
- H3: At saturated dependencies, throughput is similar across models that can reach the limit; tail latency and slot occupancy differ.
- H4: Cancellation semantics differ across models; the fan-out timeout path should cancel unfinished child handles, while a single immediate slot snapshot is insufficient to establish eventual release.

---

## 3. Novelty and Contributions

This work does **not** aim to discover a new concurrency primitive. Its contributions are **methodological and empirical**, oriented toward service design:

1. **Five models on one logical request.** Platform threads, virtual threads, Scala `Future`, ZIO fibers, and Kotlin coroutines run the **same logical request**, each implemented idiomatically, with both a blocking and (for `Future`, ZIO, coroutines) a non-blocking wait on the dependency. The five implementations are not a full factorial design; differences are attributed to the model only where the scenario isolates one factor.

2. **Bottleneck-shift scenarios.** Five controlled capacity cells separate a small worker pool from a larger dependency cap and a larger worker pool from a smaller dependency cap. The result is a bounded comparison of pool-limited and stub-limited regimes, rather than a full factorial sweep.

3. **Shared benchmark harness.** A reusable closed-loop generator with fixed in-flight concurrency, controlled stub dependencies (latency, concurrency cap), unified metrics, and run-level provenance supports fair comparison and reproducibility.

4. **Cancellation and resource retention.** Measurement of timeout propagation and the immediate slot snapshot on fan-out requests addresses a gap in throughput-only comparisons, while explicitly separating this observation from proof of eventual resource release.

5. **Design-oriented outcomes.** A **models × properties** table, recommendations on **where to bound parallelism**, and explicit scope (stub dependency, single JVM, fixed request logic)—not a “fastest framework” ranking.

---

## 4. State of the Art (Early Literature Review)

**JVM concurrency foundations.** Classic treatment of threads, pools, and safety appears in Goetz et al. (*Java Concurrency in Practice*). The Java Memory Model and happens-before rules underpin all models compared here.

**Virtual threads and structured concurrency.** JEP 444 introduced virtual threads as lightweight JVM threads that unmount from carrier threads during blocking I/O. JEP 525/533 develop structured concurrency via `StructuredTaskScope`, emphasizing scoped lifetimes and cancellation—conceptually related to fan-out in backend requests. Official JDK documentation and OpenJDK materials describe intended use with blocking JDBC and HTTP clients.

**Scala async models.** Scala’s `Future` and `ExecutionContext` decouple task submission from a thread pool; performance depends strongly on pool choice and blocking discipline. ZIO provides a fiber-based runtime with explicit blocking and interruption; documentation and community benchmarks compare ZIO to other effect systems but rarely isolate substrate vs. abstraction under dependency limits.

**Kotlin coroutines.** Kotlin’s suspend functions and dispatchers map coroutines onto thread pools; integration with Loom/virtual threads is documented for recent Kotlin/JDK combinations. Structured concurrency (`coroutineScope`, cancellation) is the idiomatic answer to fan-out lifecycle.

**Backend performance and saturation.** Kleppmann (*Designing Data-Intensive Applications*) and SRE literature emphasize bottlenecks, backpressure, and tail latency. Dean and Barroso (“The Tail at Scale”) explain why saturated systems degrade at high percentiles. Little’s Law relates concurrency, service time, and queueing—usable as a sanity check for stub-limited throughput.

**Existing benchmarks and gaps.** Blog posts and JEP-related benchmarks often compare platform vs. virtual threads on micro-benchmarks or HTTP servers without varying dependency limits or reporting post-saturation tail latency. Effect-system comparisons (ZIO vs. cats-effect vs. futures) focus on runtime overhead, not **architectural limit placement**. **Gap addressed by this thesis:** controlled separation of pool vs. dependency limits, unified workflow across five models, and cancellation/slot-release measurements.

---

## 5. Goal of the Thesis

**Goal:** To determine the **advantages, limitations, and boundaries of applicability** of the five concurrency models against the property list, and to derive recommendations for choosing a model for a JVM backend service.

**Tasks:**

1. Document the property list and the five models.
2. Build a benchmark with a **stub external service** (response delay, concurrency limit, occupied-slot accounting).
3. Run scenarios: CPU-only; I/O below the worker limit; non-blocking I/O; a pool-bound dependency path; a stub-bound dependency path; fan-out; cancellation.
4. Produce a summary table and architecture recommendations.

**Object of study:** JVM backend services with parallel request processing.

**Subject of study:** Differences among concurrency models **on the property list**, for **one fixed logical request structure**.

**Research question (aligned with the thesis text):** What are the trade-offs between JVM concurrency models, and under which workload characteristics and architectural requirements is each model preferable for backend services?

**Expected result:** The property list; key scenario results for all five models; a comparative table; recommendations; explicit applicability boundaries.

**Out of scope:** Open-loop overload and offered-rate goodput; CPU/heap profiling; controlled child-failure experiments; a post-quiescence cancellation release timeline; distributed actor systems; comparison of reactive streams (Project Reactor); dedicated study of retry policies; low-level CPU cache effects; carrier pinning in `synchronized`/native code; multi-node deployment; production traffic traces; exhaustive comparison of all HTTP/JDBC clients.

---

## 6. Detailed Work Plan and Schedule

| Month | Period (example) | Activities | Deliverables |
|-------|------------------|------------|--------------|
| **1** | Oct 2026 | Draft RQs and hypotheses; literature review; fix shared request workflow and property list | Proposal approved; literature matrix; workflow diagram |
| **2** | Nov 2026 | Design benchmark architecture (shared harness + pluggable backends); equivalence criteria; stub dependency spec | Architecture doc; harness MVP (Java platform + virtual) |
| **3** | Dec 2026 | Implement Java backends; scenarios: CPU-only, I/O below/above dependency limit; metrics pipeline (CSV) | Runnable Java experiments; draft Chapter 3 (methods) |
| **4** | Jan 2027 | Scala: blocking on pool, `Future`, ZIO fibers; align with equivalence criteria | Three Scala backends integrated |
| **5** | Feb 2027 | Kotlin coroutines backend; matrix experiments (pool size × dependency limit × in-flight) | Full five-model harness; raw result datasets |
| **6** | Mar 2027 | Composite request + cancellation/slot-release experiments; optional analytical model (Little’s Law) vs. data | Cancellation study; draft results chapter |
| **7** | Apr 2027 | Statistical aggregation, figures, comparative analysis; write Chapters 1–2 and 4 | Complete draft thesis text |
| **8** | May 2027 | Revision, supervisor feedback, reproducibility package (README, scripts), defense preparation | Final thesis + appendix (code, configs) |

**Milestones**

- End of Month 2: harness demonstrates bottleneck shift for two Java models.
- End of Month 5: all five models run the same scenario suite.
- End of Month 6: cancellation experiment complete or hypothesis explicitly rejected with evidence.
- End of Month 8: submission.

**Risks and mitigation**

| Risk | Mitigation |
|------|------------|
| Logic drift between languages | Single written equivalence checklist; shared stub; code review per backend |
| Scala/Kotlin toolchain friction | Start Java-only matrix in Month 3; parallel toolchain setup in Month 4 |
| Obvious results only at saturated stub | Prioritize matrix cells where pool size is below vs. above the external limit |
| Cancel behavior dominated by HTTP client | Use one client per model or in-process stub with explicit slot accounting |

---

## 7. References

1. Goetz, B., Peierls, T., Bloch, J., Bowbeer, J., Holmes, D., & Lea, D. (2006). *Java Concurrency in Practice*. Addison-Wesley. (Standard reference on JVM threads, pools, and safety.)

2. Kleppmann, M. (2017). *Designing Data-Intensive Applications*. O’Reilly Media. https://www.oreilly.com/library/view/designing-data-intensive-applications/9781491903063/

3. OpenJDK. (2023). JEP 444: Virtual Threads. *Status: Final.* https://openjdk.org/jeps/444

4. OpenJDK. (2025). JEP 525: Structured Concurrency (Preview). https://openjdk.org/jeps/525 *(Preview API; cite current JEP number for the JDK version you use in experiments.)*

5. Oracle Corporation. *Virtual Threads* (Java SE 21). https://docs.oracle.com/en/java/javase/21/core/virtual-threads.html

6. Odersky, M., Spoon, L., Venners, B., & Sommers, F. (2021). *Programming in Scala* (5th ed.). Artima Press. https://www.artima.com/shop/programming_in_scala_5ed

7. ZIO Contributors. *ZIO Documentation* (Runtime, fibers, concurrency). https://zio.dev and https://zio.dev/reference/core/runtime/

8. JetBrains. *Coroutines guide* (Kotlin). https://kotlinlang.org/docs/coroutines-guide.html

9. Dean, J., & Barroso, L. A. (2013). The Tail at Scale. *Communications of the ACM*, 56(2), 74–80. https://doi.org/10.1145/2408776.2408794

10. Beyer, B., Jones, C., Petoff, J., & Murphy, N. R. (Eds.). (2016). *Site Reliability Engineering*. O’Reilly Media. https://sre.google/sre-book/table-of-contents/

11. Little, J. D. C. (1961). A Proof for the Queuing Formula: L = λW. *Operations Research*, 9(3), 383–387. https://doi.org/10.1287/opre.9.3.383

12. Oracle Corporation. *StructuredTaskScope* (Java SE 21 API). https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/concurrent/StructuredTaskScope.html

13. Bonér, J., et al. (2014). *The Reactive Manifesto*. https://www.reactivemanifesto.org *(Background on backpressure and responsiveness; optional context, not a primary technical source for JVM models.)*

14. OpenJDK. *JMH: Java Microbenchmark Harness*. https://github.com/openjdk/jmh and https://openjdk.org/projects/code-tools/jmh

15. HikariCP. *About Pool Sizing* (Wiki). https://github.com/brettwooldridge/HikariCP/wiki/About-Pool-Sizing
