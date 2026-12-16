# Comparative Analysis of Concurrency Models for JVM-based Backend Services

## 1. Opening · 0:00–0:15

Good afternoon. I’m Dmitrii Prosvirkin. My bachelor’s thesis asks when a JVM service benefits from changing how requests wait.

## 2. Why does an order page load slowly? · 0:15–0:45

You open an order page to check a delivery date. Other orders are waiting for database replies. A blocking call can keep a worker busy. Suspending the task could free that worker for you. Would that help?

## 3. Where does the request wait? · 0:45–1:25

On the left, all four workers are waiting for replies. Four connections are free. Your request is queued for a worker. You could use a spare connection if a worker became available.

On the right, your worker has started, but eight other requests hold all eight connections. More workers cannot create a connection. The database itself may still have spare capacity.

## 4. When does freeing a worker help? · 1:25–2:05

Should we change the concurrency model or resize the pool? A migration can change both how requests wait and how many calls reach the service. I wanted to separate those effects.

Each service slot can handle one call at a time. With enough clients, freeing workers should put idle slots to use. With every slot busy for similar times per call, I expected similar rates. I checked tail latency separately because the same rate can hide longer waits.

## 5. My benchmark for five JVM models · 2:05–2:45

I built a benchmark on the Java Virtual Machine. The store is an illustration. The experiment uses a simulated service inside the same process, so I can control its delay and how many calls it accepts at once.

I measured slot use and waiting time alongside completed requests per second and p99 latency. Within each run, about 99 percent of successful requests finished within that time.

## 6. How the original adapters wait · 2:45–3:20

In this table, look at the direct call column. I gave four implementations the same fixed worker budget. Even a fiber or coroutine holds a worker if it calls blocking code directly. Virtual threads bypass this application pool.

These are deliberately constrained implementations. I will also show what happens when each model can use a more suitable way to wait.

## 7. Two scenarios, two bottlenecks · 3:20–3:55

There are 64 clients. Each waits for its response before sending another request. A call takes about fifty milliseconds once it gets a slot.

The orange numbers show the predicted limits. Both settings change between rows. I later varied pool size at each service limit. I let outstanding requests finish after submissions ended.

## 8. Four workers limit throughput · 3:55–4:30

With four blocking workers, I predicted about eighty requests per second. The four short bars are close to seventy-four. Virtual threads reached 64 active calls and about 1,182 requests per second.

That looks like a sixteenfold advantage. But one path could use sixteen times as many slots. Scala and platform threads had similar rates but very different p99. In follow-up tests, even changing how Scala scheduled a callback affected the tail. Could tuning alone close the throughput gap?

## 9. How much does pool size explain? · 4:30–5:10

In six blocks I tested all orders of these Java configurations. With 64 workers, median p99 fell from 920 to 58 milliseconds. The largest paired throughput gap against virtual threads was four and a half percent. Median platform thread counts were 85 versus 22.

In the separate eight-slot scenario all five implementations reached about 149 requests per second with similar p99.

## 10. How should each implementation wait? · 5:10–6:00

What if each team can use its usual tools? I ran a second experiment with 32 clients. With a blocking client, Scala gets dedicated workers. ZIO and Kotlin move blocking calls to their I/O pools.

For an asynchronous client I built a timer-based simulator. One timer manages pending calls and separate threads publish results. Java can now compose stages. Fibers and coroutines can suspend.

I tested both interfaces at two service limits, in five randomized blocks. Each configuration ran in a fresh JVM.

## 11. What remains after tuning? · 6:00–6:45

With spare slots on the tuned paths, over 31 of 32 clients were inside the service on average. Similar rates tell us little about scheduler costs.

Below, I increased the blocking Java pool from eight workers to 32. With spare slots throughput nearly quadrupled and median p99 fell from 117 to 30 milliseconds. At four slots p99 went from 222 to 228. Tasks started sooner, but average waiting for a slot rose from 26 to 183 milliseconds at the median. Four of five rate ratios fell within ten percent of one.

## 12. How many platform threads did each use? · 6:45–7:25

Look at the first two rows on the left. With a blocking client, the Java pool peaked at 38 platform threads and the virtual implementation at 15, using median peaks. But peak resident memory went up from 62 to 77 mebibytes. CPU time per completion was close.

Memory includes startup. These are whole processes, including the simulator. Counting threads alone would have given the wrong answer about memory.

## 13. Was Kotlin 12% faster than Java? · 7:25–8:10

At four slots, dividing the separate median rates suggests Kotlin was twelve percent faster. Now look at the five paired comparisons. Only the second had a large gap. Both clients kept the slots busy, but each Kotlin call held a slot for about three milliseconds less on average.

The median paired ratio was almost exactly one. I cannot explain why the actual delay shifted. I kept all runs, including the unusual pair.

## 14. How often did requests succeed on time? · 8:10–8:45

The 23 milliseconds start when the parent request begins. All four calls must return a result for success. The client can observe that result late, so I checked elapsed time too. The columns show separate medians across five runs. Pooling only reported successes, about ten percent for Scala and nineteen percent for Kotlin arrived on time.

With a shorter budget I saw cancellation attempts. I could not tell when the slots became free.

## 15. Where should we limit concurrency? · 8:45–9:30

Back at the store, measure both queues. If workers fill first, compare resizing the pool with changing how requests wait. If connections fill first, test a limit on concurrent calls.

If both limits coincide, vary each alone and then both together. From the top left, only the diagonal move substantially increased throughput.

Before promising a faster page, repeat the test with a real database and comparable incoming traffic. Check both tail latency and the fraction of all requests that succeed on time.

Thank you. I welcome your questions.
