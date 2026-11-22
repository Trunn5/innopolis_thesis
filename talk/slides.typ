// Thesis progress talk
// Build: typst compile talk/slides.typ talk/build/slides.pdf

#import "@preview/polylux:0.4.0": *

#set page(paper: "presentation-16-9")
#set text(size: 22pt, font: "Helvetica Neue")
#set par(justify: false, leading: 0.65em)

#let accent = rgb("#1f4e79")
#let muted = rgb("#6b6b6b")

#show heading.where(level: 2): it => block(
  below: 0.9em,
  text(size: 32pt, weight: "semibold", fill: accent, it.body),
)

#let small(body) = text(size: 17pt, fill: muted, body)

// ---------------------------------------------------------------- title

#slide[
  #set align(horizon)
  #text(size: 31pt, weight: "bold")[
    Comparative Analysis of Concurrency Models for JVM-based Backend Services
  ]
  #v(1em)
  Dmitrii Prosvirkin, Innopolis University \
  #small[Supervisor: Eugene Zouev]
  #v(0.6em)
  #small[Thesis progress talk · November 2026]
]

// ---------------------------------------------------------------- problem

#slide[
  == The problem

  A JVM backend limits parallel work in several places at once:

  - the thread pool that runs requests;
  - the concurrency cap of an external dependency;
  - memory and CPU of the runtime.

  Which of these runs out first depends on the *concurrency model*.

  #v(0.5em)
  Design question: where must the bound on parallel work be placed,
  and what happens to a request that is cancelled?
]

// ---------------------------------------------------------------- gap

#slide[
  == Why this is hard to compare today

  - Public benchmarks usually report throughput for *one* scenario.
  - Scheduling substrate (platform vs virtual threads) and abstraction
    (`Future`, ZIO, coroutines) are often confounded.
  - Overload behaviour and cancellation are rarely measured.

  #v(0.7em)
  Gap: a comparison on *one fixed workload* along a *property list*,
  not a ranking of the fastest library.
]

// ---------------------------------------------------------------- RQ

#slide[
  == Research question

  *RQ0.* How does the choice of concurrency model on the JVM change the
  limits of a backend service, and where in the architecture must a bound
  on parallel work be set?

  #v(0.5em)
  #small[Supporting questions]

  - *RQ1* I/O-bound work: pool or dependency cap — which saturates first?
  - *RQ2* CPU-only work: do models converge, what overhead remains?
  - *RQ3* in-flight above the cap: what happens to tail latency?
  - *RQ4* cancellation: is the dependency slot released?
  - *RQ5* does a simple queueing bound predict the bottleneck?
]

// ---------------------------------------------------------------- models

#slide[
  == Five models, one workload

  #table(
    columns: (auto, 1fr),
    inset: 7pt,
    stroke: (bottom: 0.5pt + muted),
    [*Model*], [*How the request waits*],
    [Platform threads], [fixed pool, blocking call],
    [Virtual threads], [thread per request, same blocking call],
    [Scala `Future`], [`ExecutionContext` pool, blocking call],
    [ZIO fibers], [fibers on a fixed worker pool],
    [Kotlin coroutines], [dispatcher over a thread pool],
  )

  #v(0.6em)
  Same request logic everywhere; only scheduling and waiting differ.
]

// ---------------------------------------------------------------- request

#slide[
  == One request, identical for all models

  #text(size: 26pt)[
    CPU loop → `k` parallel calls to a stub service → timeout ⇒ cancel
  ]

  #v(0.8em)
  Equivalence checklist:

  - the same CPU loop and the same stub instance for every model;
  - fan-out is really parallel: 4 calls of 20 ms take ≈ 20 ms, not 80 ms;
  - the pool size is one parameter; virtual threads have no pool;
  - cancellation is idiomatic per model and recorded in the results.
]

// ---------------------------------------------------------------- properties

#slide[
  == What we compare: the property list

  - *Resources and limits* — first exhausted resource, OS thread count,
    overhead at equal load, sustainable in-flight.
  - *Behaviour under load* — throughput, p95/p99, overload.
  - *Cancellation* — slot released? sibling calls stopped?
  - *Waiting* — blocking wait vs explicit non-blocking wait.
  - *Engineering* — error behaviour, where limits are configured,
    effort to implement the same logic.

  #v(0.6em)
  #small[First three groups are measured; the rest are discussed
    against the literature.]
]

// ---------------------------------------------------------------- design

#slide[
  == Benchmark architecture

  ```
  runner (CLI)
    │  parameters: model, workers, duration, D, N
    ├── Workload ── one request: CPU loop + calls to stub
    └── model.run(workers, deadline) → latencies
                                        │
                          throughput, p50, p99 → stdout / CSV
  ```

  - *Harness* owns the conditions: stub, warm-up, measurement window,
    metric collection.
  - *Model* owns only mechanics: what runs the request loops, how calls
    are parallelised, how cancellation is done.
]

// ---------------------------------------------------------------- stub

#slide[
  == Stub external service

  - Fixed delay `D` per call.
  - At most `N` concurrent calls; the queue is fair, otherwise a thread
    that just released a slot grabs it back and the wait time is skewed.
  - Counters: occupied slots, peak, wait time for a slot.
  - In-process, not HTTP; load is closed-loop.

  #v(0.6em)
  #small[This is what makes “dependency saturation” measurable at all.]
]

// ---------------------------------------------------------------- metrics

#slide[
  == Metrics

  #table(
    columns: (auto, 1fr),
    inset: 7pt,
    stroke: (bottom: 0.5pt + muted),
    [*Metric*], [*Why*],
    [throughput], [how much the service sustains],
    [p50 / p95 / p99], [typical and tail latency — RQ3],
    [OS thread count], [what the pool actually costs],
    [occupied slots, peak], [is the dependency the bottleneck],
    [slot wait time], [how long requests queue on the dependency],
    [`timed_out`], [cancellation — RQ4],
  )

  #v(0.5em)
  #small[Warm-up first, then a fixed measurement window.]
]

// ---------------------------------------------------------------- status

#slide[
  == Current status: v0 prototype

  - Java 21, Gradle, one module, four classes.
  - Models implemented: *platform* and *virtual*.
  - The shared request contract is already in place.

  #v(0.6em)
  ```
  ./gradlew run --args="--model virtual --workers 64"
  ```

  #v(0.6em)
  #small[Design document and staged plan live next to the code:
    `benchmark/docs/DESIGN.md`, `benchmark/docs/TASKS.md`.]
]

// ---------------------------------------------------------------- smoke

#slide[
  == First smoke run (preliminary)

  #table(
    columns: (auto, auto, auto, auto),
    inset: 7pt,
    stroke: (bottom: 0.5pt + muted),
    [*Model*], [*Throughput*], [*p50*], [*p99*],
    [platform, pool 8], [≈ 340 req/s], [24 ms], [25 ms],
    [virtual], [≈ 1 380 req/s], [48 ms], [50 ms],
  )

  64 workers · delay 20 ms · cap 32 · 1 second.

  #v(0.6em)
  *Not a conclusion yet:*

  - one-second run, no warm-up;
  - waiting in the executor queue is not counted in latency, so p99 is
    understated — exactly the metric RQ3 relies on.
]

// ---------------------------------------------------------------- gaps

#slide[
  == Not implemented yet

  - Fan-out: the request makes one sequential call, not `k` parallel ones.
  - Timeout and cancellation, `timed_out` accounting.
  - Slot counters in the stub.
  - Scenarios and CSV output.
  - Three of five models.

  #v(0.6em)
  Two measurement defects are documented and scheduled first:
  queueing time missing from latency, and a shared `volatile` sink that
  distorts the CPU-only scenario.
]

// ---------------------------------------------------------------- roadmap

#slide[
  == Plans for the rest of the year

  #table(
    columns: (auto, 1fr),
    inset: 7pt,
    stroke: (bottom: 0.5pt + muted),
    [*When*], [*What*],
    [November], [trustworthy meter: warm-up, real elapsed time; stub with
      slots and counters; scenarios and CSV],
    [December], [OS-thread sampler; parallel fan-out; timeout and
      cancellation; draft of Chapter 3],
    [January], [Scala `Future` and ZIO models; multi-module build],
    [February], [Kotlin coroutines; full 5-model matrix; non-blocking
      variant],
    [March–April], [queueing prediction for RQ5; repeats and plots],
    [May], [reproducibility package and appendix],
  )
]

// ---------------------------------------------------------------- outcome

#slide[
  == Expected outcome

  - A property table: model × property, each row marked *measured*,
    *literature* or *out of scope*.
  - Architecture recommendations: where to bound parallelism, what to
    expect under overload, what cancellation costs.
  - A reproducible benchmark as the artifact behind Chapters 3–5.
]

// ---------------------------------------------------------------- threats

#slide[
  == Threats to validity

  - Closed-loop load: no open-loop arrival process yet (coordinated
    omission).
  - In-process stub, not a real network call.
  - One JVM, fixed hardware; JIT and GC add noise.
  - One workload: no retries, caches or multi-node effects.

  #v(0.6em)
  #small[All of them are stated explicitly rather than hidden.]
]

// ---------------------------------------------------------------- thanks

#slide[
  #set align(horizon)
  #text(size: 36pt, weight: "bold", fill: accent)[Thank you]

  #v(0.8em)
  Questions and discussion

  #v(1em)
  #small[Code: `benchmark/` · design: `benchmark/docs/DESIGN.md` ·
    plan: `benchmark/docs/TASKS.md`]
]
