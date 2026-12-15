# Comparative Analysis of Concurrency Models for JVM-based Backend Services

## 1. Opening · 0:00–0:15

Good afternoon. I’m Dmitrii Prosvirkin. My bachelor’s thesis asks when changing how a backend handles simultaneous requests actually helps its users.

## 2. Why does an order page load slowly? · 0:15–0:45

Imagine you are waiting for a parcel. You open the store’s website to check the delivery date. The application asks the database for your order, and you wait several seconds for the page to load. Other customers keep clicking. Should the team let more requests run at once?

## 3. Where does the request wait? · 0:45–1:25

Each filled circle represents a busy resource. On the left, all four application workers are waiting for database replies. Four connections are still free. Your request needs a worker before it can use one, so another worker could help immediately.

On the right, a worker has already started your request. Eight other requests hold all eight connections. Adding another worker would leave you waiting in the same queue. Both situations look identical to a customer.

## 4. When does a different model help? · 1:25–2:05

This distinction matters during a migration to Java virtual threads. A worker pool may have protected a database by limiting how many queries reached it. Removing that protection can increase delays.

In the studies I reviewed, I found no comparison of all five models with separate controls for both limits. I expected freeing workers to help when the service had spare capacity. Once all slots stayed busy, I expected similar throughput across models.

## 5. My benchmark for five JVM models · 2:05–2:45

I built a benchmark on the Java Virtual Machine. The store is an illustration. The experiment uses a simulated service inside the same process, so I can control its delay and how many calls it accepts at once.

Each active call takes one slot. I measured slot use and waiting time alongside completed requests per second and p99 latency. Within each run, about 99 percent of successful requests finished within that time.

## 6. How the original adapters wait · 2:45–3:20

In this table, look at the direct call column. I gave four implementations the same fixed worker budget. Even a fiber or coroutine holds a worker if it calls blocking code directly. Virtual threads bypass this application pool.

These are deliberately constrained implementations. I will also show what happens when each model can use a more suitable way to wait.

## 7. Two scenarios, two bottlenecks · 3:20–3:55

There are 64 clients. Each waits for its response before sending another request. A call takes about fifty milliseconds once it gets a slot.

The orange numbers show the predicted limits. Both settings change between rows. I later varied pool size at each service limit. I used one second of warm-up, two seconds for submissions and time to finish outstanding requests.

## 8. Four workers limit throughput · 3:55–4:30

With four blocking workers, I predicted about eighty requests per second. The four short bars are close to seventy-four. Virtual threads reached 64 active calls and about 1,182 requests per second.

That looks like a sixteenfold advantage. But one path could use sixteen times as many slots. Could we get similar throughput just by changing a setting?

## 9. A larger Java pool closes the gap · 4:30–5:10

I tested all six orders of these three configurations. The large pool and virtual threads both reached 64 active calls. Their largest paired throughput difference was four and a half percent. The JVM used about 85 platform threads for the large pool and 22 for virtual threads.

With just eight service slots, all five original implementations handled about 149 requests per second. A larger pool could move the queue without making the page faster.

## 10. How should each implementation wait? · 5:10–6:00

What if each team can use its usual tools? I ran a second experiment with 32 clients. With a blocking client, Scala gets dedicated workers. ZIO and Kotlin move blocking calls to their I/O pools.

For an asynchronous client I built a timer-based simulator. One timer manages pending calls and separate threads publish results. Java can now compose stages. Fibers and coroutines can suspend.

I tested both interfaces at two service limits, in five randomized blocks. Each configuration ran in a fresh JVM.

## 11. What remains after tuning? · 6:00–6:45

With 64 slots, the five tuned implementations reached 32 active calls. Within each API, median paired rates were close to the Java reference. That does not establish equivalence.

The bottom row tests the prediction. I increased the blocking Java pool from eight to 32. I predicted more than twice the throughput with spare slots and a change within ten percent at four slots. The measured ratios were 3.99 and 0.99.

## 12. How many platform threads did each use? · 6:45–7:25

Look at the first two rows on the left. With a blocking client, the Java pool peaked at 38 platform threads and the virtual implementation at 15, using median peaks. But peak resident memory went up from 62 to 77 mebibytes. CPU time per completion was close.

Memory includes startup. These are whole processes, including the simulator. Counting threads alone would have given the wrong answer about memory.

## 13. Was Kotlin 12% faster than Java? · 7:25–8:10

At four slots, dividing the separate median rates suggests Kotlin was twelve percent faster. Now look at the five paired comparisons. Only the second had a large gap. Both clients kept the slots busy, but each Kotlin call held a slot for about three milliseconds less on average.

The median paired ratio was almost exactly one. I cannot explain why the actual delay shifted. I kept all runs, including the unusual pair.

## 14. Did successful requests meet the deadline? · 8:10–8:45

A successful response can still arrive too late. In a separate test, I gave each request twenty-three milliseconds. Scala and Kotlin reported over half as successful. When I checked elapsed time, the median share of timely successes per run was below ten percent for both adapters.

In the earlier timeout test I observed cancellation attempts. I could not tell when the child calls actually released their slots.

## 15. Where should we limit concurrency? · 8:45–9:30

Back at the store, I would measure worker activity, connection use and time spent in each queue. If workers fill first, compare tuning the pool with changing how requests wait. If connections fill first, limit concurrent calls and check how long customers wait.

The benchmark gives the team a way to test those explanations before migrating. The next step is to repeat the comparison with a real database and traffic that keeps arriving as responses slow down.

Thank you. I welcome your questions.
