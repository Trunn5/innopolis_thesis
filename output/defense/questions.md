# Mock defence · First round

These rehearsal questions draw on earlier mock defences. Slide numbers and answers reflect the extended experiments. The 827 main runs use closed-loop clients. The 171-run scaling pilot is reported separately.

## 1. A capacity bound already predicts the throughput ordering on slide 8. What did your experiment establish that a practitioner could not have inferred from that bound and the Java 21 guidance alone?

The bound assumes that callers actually overlap their waits. It does not tell us whether an adapter achieves that overlap or how long its slowest requests take. In the asynchronous control the platform path reached 14 active calls, while the other four reached 64. In the small-pool test Scala and the platform pool both delivered about 74 requests per second, yet their median p99 estimates were 1,421 and 867 milliseconds. Those differences require measurements. The contribution is a common way to check the prediction and diagnose where it fails across five implementations.

*Check against Chapter 4, Tables 4.1–4.4 and §§4.2.1–4.2.2.*

## 2. In your four-worker comparison, how much of the observed sixteenfold speedup can you attribute to virtual threads themselves? Which comparison in your data comes closest to answering that question?

I cannot isolate a causal fraction. Slide 9 shows the closest control.

The original factor of 15.9 describes two different concurrency budgets. In 18 follow-up runs, changing only the platform pool from four to 64 raised median throughput from 70.9 to 1,138.0 requests per second. Virtual threads delivered 1,115.4. At equal peak occupancy the virtual-to-platform rate ratio ranged from 0.955 to 1.015 within blocks. The large gap disappeared. The clear remaining difference was 22 versus 85 JVM-wide platform threads. This does not establish equal CPU or memory cost.

## 3. The original matrix used 14 platform workers in the asynchronous control. Where does 14 come from, what resource executes the 20 ms delay, and how do you know that resource did not set the observed ceiling?

The runner defaults the application pool to the JVM's available processor count, which was 14. The stub uses a separate pool of 64 platform threads. Each platform worker waits on a completion handle, so that path can submit only 14 outstanding calls. Its peak was 14. The same stub supported 64 calls on other paths, which rules out a hard stub limit of 14. At 64, client population, stub workers and permits coincide. I cannot separate their effects at that ceiling. I would change the stub code to vary the executor and permit count independently.

*Check against Main.java, io-nonblocking, StubExternalService.java and §4.2.2.*

## 4. At 149 requests per second, 64 clients imply a mean cycle time of about 430 ms. You accounted for 341 ms of permit wait and a nominal 50 ms call. Reconcile the remaining 39 ms using your actual measurement boundaries.

Take platform run four so the figures come from one run. There were 360 completions at 148.48 per second. The elapsed time including drain was about 2.425 seconds. Dividing 64 by the rate gives 431.03 milliseconds, but the measured mean request latency was 395.72. Of that, 341.84 was permit wait, leaving 53.88, or 3.88 above the nominal delay. The other 35.31 milliseconds is outside the individual request timers. Clients stop replacing requests at the cutoff and finish at different times, so the population does not stay at 64 over the entire interval. Startup and gaps between requests also count. I cannot allocate those 35.31 milliseconds more precisely from these rows.

*Check against matrix.csv, platform-threads, io-stub-bound, repeat 4. For S successful requests, elapsed time T and no failures, the unmeasured client time per completion is (64T − sum of request durations) / S. Throughput is rounded in the CSV.*

## 5. In a two-second submission window at 74 requests per second, how many observations support the reported Scala p99? Explain how requests still outstanding at the cutoff affect both that percentile and your throughput denominator.

The five runs had 186, 192, 193, 202 and 186 successes. The median p99 of 1,420.82 milliseconds comes from run two. With 192 observations, the nearest-rank rule selects rank 191, the second largest. Requests admitted before the cutoff finish and contribute their full latency. The denominator also includes their drain, so run two lasted about 2.61 seconds. The p99 is sensitive to individual observations. The p95 and the peak of exactly four in every run support the broader queueing interpretation. Six longer uninstrumented Scala runs still gave a median p99 near 1.48 seconds. The paired callback tests on slide 12 examine one mechanism. Each long run still has only about ten requests at or above p99.

*Check against matrix.csv, scala-future, io-pool-bound, Meter.java and §4.2.1.*

## 6. Eight clients issue four calls each, yet you recorded 34 occupied slots. Walk us through an admissible sequence of events that produces 34. Which part of that sequence does your instrumentation directly observe?

Suppose one parent times out. Two old children release their permits and two have yet to run their cleanup. The replacement parent starts four new calls while the other seven parents still have 28 calls. That gives 28 plus four plus two. Another timeout can sample 34 just before requesting cancellation. This is one possible ordering. For Scala the median cancellation snapshot was 34 and the median overall peak was 35. The counter records only global occupancy at the attempt and retains the maximum. It cannot identify generations or prove that any permit leaked. I would trace acquisition, cancellation and release per child and wait for the system to drain.

*Check against §3.4, Table 4.6 and StubExternalService.AsyncCall.cancel.*

## 7. Your final slide recommends placing a limit at the call site. What evidence in your experiments distinguishes that policy from limiting admission at the service entrance, and when would you choose the latter?

I did not test competing admission policies. The eight-slot run shows that the queue can move to a shared dependency. A call-site limit is an architectural recommendation informed by Java guidance and the literature. It can protect a particular dependency while allowing unrelated endpoints to proceed. I would add admission control at the entrance if arrivals threaten memory or the latency budget before requests even reach the client. To compare policies I would hold offered load and deadlines fixed and measure timely completions, rejection rates and impact on unrelated requests.

*Check against Chapter 2 §2.2 and Chapter 5 §§5.3 and 5.5.*

## 8. Suppose an external load generator sends 200 requests per second into the eight-slot configuration for one minute. Which findings from the original eight-slot experiment would you expect to survive, and what would you measure to test that expectation?

With one 50 millisecond call per request, eight slots still give an ideal long-run ceiling of 160 calls per second. Starting empty, 12,000 arrivals in a minute exceed the ideal 9,600 completions by at least 2,400. With unlimited buffering and no losses that is unfinished work at the cutoff. With admission limits it may include rejections or expirations. I would not carry over the 435 millisecond p99 or assume exactly 149 completions per second. I would timestamp scheduled arrivals independently of responses and track queue length, deadline goodput, rejections, timeouts and drain.

*This is a hypothetical calculation. The separate open-loop pilot used 64 slots and did not test this eight-slot case.*

# Mock defence · General committee round

## 9. Why is this a timely software engineering problem for teams that already follow Java 21 guidance? Identify one consequential decision for which the evidence you reviewed was insufficient.

A team can follow the semaphore guidance and still spend a sprint replacing a waiting mechanism that is not limiting throughput. A server with thousands of idle connections and a service with eight busy database permits both look I/O-bound. Only the latter must wait for a scarce downstream slot on each call. The reviewed Java studies and framework comparisons did not tell me whether a Scala or Kotlin adapter under the same limit actually uses all eight slots. Measuring that makes the migration decision testable.

## 10. Which parts of the work are your own intellectual and engineering contributions? Describe one design decision you personally made and how a different choice could have changed the conclusions.

The project's contribution is a common request contract, five adapters and a test that checks proposed bottlenecks against occupancy and latency. A consequential design decision was to start the request timer before per-request scheduling. Starting only when a worker entered the stub would omit much of the delay experienced by a waiting client. For example, a 50 ms service delay coexisted with a platform p99 near 867 ms.

**Personal evidence required before presenting.** Explain who made that decision, how it was implemented and what you personally verified. Only claim it as your decision if that is true. Name any assistance, including AI assistance, as appropriate. The repository alone cannot establish individual authorship.

## 11. What makes this an empirical research project beyond a working benchmark? State your most important falsifiable claim, an observation that would overturn it, and the strongest remaining alternative explanation for your findings.

The benchmark tests whether effective waiting capacity predicts where the queue appears. With 64 clients, eight permits and enough workers, I expect every tested path to keep the dependency nearly full. A path repeatedly leaving half the permits idle while its clients queue upstream would contradict that prediction. All paths reached eight, mean occupancy was 7.6 to 8.0, and mean permit wait was about 341 ms. Shared stub behavior and the closed client population could still mask scheduler differences. That limits the conclusion to these configurations.

## 12. A team using Scala Future has one sprint to address slow requests and cannot migrate its stack. What concrete result of your thesis can the team use on Monday, how will it judge success, and what outcome would make you withdraw your recommendation?

The original Scala trace suggests checking whether a completed call sits in a queue before the caller learns the result. In a fused task, a short inline callback lowered p99 but raised p50. The original chain still had an intermediate continuation and p99 rose in five of six pairs. Test the actual callback graph. Avoid moving blocking work onto a completion thread. First log scheduling delay, connection acquisition time, active connections and request p99. In the small-pool test Scala used four of 128 slots. If the team sees that pattern, compare the current path with a dedicated blocking pool or an asynchronous client, keeping the dependency budget fixed. Agree on a target p99 and minimum timely completion rate before the test. I would withdraw the change if it simply shifts the queue to the database, increases timeouts or violates the downstream budget. The thesis gives a diagnostic test, not a production pool size.

# Comparing the client contracts

## 13. Why give some implementations more workers?

The first experiment asks what happens if four adapters call a blocking API on a small application pool. The second asks what a team can achieve with the same client contract if it can change executors. The tuned Java control is essential. I count the runtime workers as part of the process and keep the client count and service cap fixed. This tests complete implementations. It cannot isolate the cost of a language feature.

## 14. Is your asynchronous client just another blocking pool?

In the original control the simulator assigns a worker to each active call. In the later comparison one timer schedules expirations and two threads publish results. The timer admits the next request before publishing the previous result. This removes the sleeping worker per pending request. It still leaves scheduling and publication overhead. The test does not model a network stack.

## 15. What happened to the queue when permit wait fell to zero?

In the earlier four-slot control the virtual adapter reported 161 ms mean permit wait on direct calls and about zero after offloading. Both paths had p99 near 200 ms. The timer for permit wait started after the executor queue. In the new comparison I timestamp submission before admission, then measure holding, publication and observation separately. I cannot recover the old executor wait from the old permit counter.

## 16. Are equal heap sizes and processor counts enough to show equal resource use?

No. They set JVM parameters. They do not reserve CPU time or cap total resident memory. I report process CPU time per completion through drain, lifetime peak resident memory and peak platform threads during measurement. Runtime startup can affect memory. Process data include the simulated service. A deployment decision requires a real client under an enforced resource budget.

## 17. How did you decide when two results were close?

For each cap and contract I compared each implementation with the Java reference in the same execution block. I set descriptive bands of ten percent for rate and twenty percent for p99 before the measured series. The median of five paired ratios is the decision statistic. I also inspect each pair and the inner window. This does not establish statistical equivalence.

## Why did only nine runs pass on slide 15?

Each square represents a JVM run. The generator failed the check if more than 0.1% of scheduled requests were missed or inserted late, or if p99 wake-up delay exceeded one arrival interval. These are delivery checks. A request that reached admission could still be rejected. We timed successful responses from scheduled arrival and included all scheduled positions in the denominator for timely success.

## How do the 72 runs on slide 15 relate to the 171 pilot runs?

The first build had 68 closed-loop runs, 72 scheduled workload runs, twelve sensitivity checks and a zero-delay probe. Two later builds added nine checks each. In the second build the probe passed at 8,000 arrivals per second. Under mixed load at 1,600 arrivals per second the same build missed 3,029 of 4,800 positions. I would isolate the generator and verify delivery under load before comparing sustainable arrival rates.
