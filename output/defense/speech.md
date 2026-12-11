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

I found no study comparing all five models while varying worker and service limits independently. I expected freeing workers to help when the service had spare capacity. Once all slots stayed busy, I expected similar throughput across models.

## 5. My benchmark for five JVM models · 2:05–2:45

I built a benchmark on the Java Virtual Machine. The store is an illustration. The experiment uses a simulated service inside the same process, so I can control its delay and how many calls it accepts at once.

Each active call takes one slot. I measured slot use and waiting time alongside completed requests per second and p99 latency. Within each run, about 99 percent of successful requests finished within that time.

## 6. How each model waits · 2:45–3:20

Look at the direct call column. I gave four implementations the same fixed worker budget. A blocking call holds a worker even in ZIO or Kotlin. Virtual threads bypass this application pool.

In the asynchronous test, the service runs calls on its own threads. Scala can resume work through a callback. ZIO and Kotlin can suspend the task while another request uses the worker.

## 7. Two tests move the bottleneck · 3:20–3:55

There are 64 clients. Each waits for its response before sending another request. A call takes 50 milliseconds once it gets a slot.

The orange numbers show the predicted limits. Both settings change between rows. To isolate pool size, I later varied it at each service limit. The initial runs had one second of warm-up and two seconds for submissions, followed by time to finish outstanding requests.

## 8. Four workers limit throughput · 3:55–4:35

At fifty milliseconds per call, four workers could ideally finish eighty requests per second. The four short bars are close to seventy-four. Virtual threads reached 64 active calls and about 1,182 requests per second.

The last column raises another question. Scala had a higher p99 than every other fixed pool in all five runs. Each Scala run had only about two hundred completions, so I investigated that result separately. First, could we close the throughput gap by simply increasing the pool?

## 9. A larger Java pool closes the gap · 4:35–5:20

I tested all six orders of these three configurations. The large pool and virtual threads both reached 64 active calls. Their largest difference in throughput was about four and a half percent. Across the whole process, the corresponding platform thread counts were 85 and 22.

Could the short window explain the similar rates? I repeated the comparison in six longer pairs and counted completions in the middle ten seconds. The gap stayed below zero point six percent in every pair. That supports the same conclusion without establishing statistical equivalence.

## 10. Throughput levels off at the first limit · 5:20–6:10

I tested six Java pool sizes, from four to ninety-six workers, at both service limits. On the left, the green line flattens at 64 workers because there are only 64 clients. The orange line flattens at eight because there are only eight slots.

Now look at the right. With eight slots, increasing the pool from eight to 64 raised the average time waiting for a slot from almost zero to 343 milliseconds. The p99 barely changed. This suggests that more of the waiting now happens at the service boundary.

## 11. Eight slots limit all five models · 6:10–6:50

Here the fixed pools have 64 workers. All five models complete about 149 requests per second with similar p99 values.

I then tested Scala, ZIO and Kotlin with eight and sixteen workers at the same eight slots. Their rates remained close. Their tails diverged. Scala’s p99 rose to about seven hundred milliseconds while ZIO and Kotlin stayed near 437. So knowing the service limit helps predict throughput. It tells us less about slow responses.

## 12. Tracing slow Scala requests · 6:50–7:40

For slow Scala requests, the call took about 54 milliseconds. Recording success could take hundreds more.

I combined computation and the call into one task. The delay persisted. Running the final callback immediately then cut p99 from about sixteen hundred and fifty to eight hundred and seventy milliseconds. Typical requests got slightly slower. Throughput hardly changed.

The original chain still had an intermediate scheduling step. There, the same change made p99 worse in five of six pairs.

## 13. When does asynchronous waiting help? · 7:40–8:10

I kept the same 32 clients, eight pool workers and twenty millisecond delay. With spare capacity, moving the call to a separate executor and resuming asynchronously nearly quadrupled throughput for Scala, ZIO and Kotlin. The platform adapter still waited on a worker. Virtual threads already handled all clients. With only four slots, nobody gained much.

## 14. When do timed-out calls release slots? · 8:10–8:45

With a fifteen millisecond budget for fifty millisecond calls, every run showed a cancellation attempt. Release times remain unknown.

Separately, twenty millisecond calls had a budget of twenty-three. Scala and Kotlin reported over half of requests as successful at the median. Under ten percent succeeded on time by the same measure.

## 15. Where should we limit concurrency? · 8:45–9:30

Back at the store, I would measure worker activity alongside the time spent waiting for database connections. If workers fill first, compare a larger pool with virtual threads or asynchronous waiting. If connections fill first, limit concurrent calls and check how long customers wait.

My contribution is a benchmark that tests these explanations before a team commits to a migration. The next step is to repeat the comparison with a real database and traffic that keeps arriving as responses slow down.

Thank you. I welcome your questions.
