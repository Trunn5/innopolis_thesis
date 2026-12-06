package com.innopolis.thesis.benchmark.zio

import com.innopolis.thesis.benchmark.harness.{ConcurrencyModel, CpuWork, Deadlines, RequestTimedOutException, ResultSink, WorkerBuffer, Workload}
import zio.{Executor, Exit, Runtime, Unsafe, ZIO}

import java.util.concurrent.{CountDownLatch, Executors, ThreadFactory, ThreadPoolExecutor}
import java.util.concurrent.atomic.AtomicInteger

/**
 * Fibers run on a fixed pool. The stub call is ZIO.attempt, so it blocks a worker
 * of that pool instead of moving to ZIO's separate blocking pool.
 */
final class ZioModel(poolSize: Int) extends ConcurrencyModel {
  if (poolSize < 1) throw new IllegalArgumentException("pool-size must be >= 1")

  private val threadId = new AtomicInteger()
  private val pool = Executors.newFixedThreadPool(poolSize, new ThreadFactory {
    override def newThread(task: Runnable): Thread = {
      val thread = new Thread(task, "zio-worker-" + threadId.incrementAndGet())
      thread.setDaemon(true)
      thread
    }
  }).asInstanceOf[ThreadPoolExecutor]

  private val executor = Executor.fromThreadPoolExecutor(pool)

  private val runtime = Unsafe.unsafe { implicit unsafe =>
    Runtime.unsafe.fromLayer(Runtime.setExecutor(executor))
  }

  override def name(): String = "zio"

  override def run(workers: Int, deadlineNanos: Long, workload: Workload, sink: ResultSink): Unit = {
    val done = new CountDownLatch(workers)
    val program =
      ZIO.foreachDiscard(1 to workers) { _ =>
        val buffer = new WorkerBuffer()
        loop(deadlineNanos, workload, buffer)
          .ensuring(ZIO.succeed {
            buffer.flushTo(sink)
            done.countDown()
          })
          .onExecutor(executor)
          .forkDaemon
      }

    Unsafe.unsafe { implicit unsafe =>
      runtime.unsafe.run(program) match {
        case Exit.Success(_) => ()
        case Exit.Failure(cause) => throw new RuntimeException(cause.prettyPrint)
      }
    }
    Deadlines.await(done, deadlineNanos)
  }

  private def loop(deadlineNanos: Long, workload: Workload, buffer: WorkerBuffer): ZIO[Any, Nothing, Unit] =
    ZIO.suspendSucceed {
      if (System.nanoTime() >= deadlineNanos) ZIO.unit
      else {
        val arrivalNanos = System.nanoTime()
        (ZIO.yieldNow *> handle(workload, buffer, arrivalNanos)).exit.flatMap {
          case Exit.Success(waitNanos) =>
            val latency = System.nanoTime() - arrivalNanos
            ZIO.succeed {
              if (workload.timeoutNanos() > 0L && latency >= workload.timeoutNanos()) {
                buffer.recordTimeout()
              } else {
                buffer.recordSuccess(latency, waitNanos)
              }
            }
          case Exit.Failure(cause) =>
            ZIO.succeed {
              if (cause.failureOption.exists(_.isInstanceOf[RequestTimedOutException])) {
                buffer.recordTimeout()
              } else {
                buffer.recordFailure()
              }
            }
        } *> loop(deadlineNanos, workload, buffer)
      }
    }

  private def handle(workload: Workload, buffer: WorkerBuffer, arrivalNanos: Long): ZIO[Any, Throwable, Long] =
    ZIO.attempt(CpuWork.run(workload.computeIterations(), buffer)).flatMap { _ =>
      if (workload.fanOut()) fanOutCalls(workload, arrivalNanos)
      else if (workload.nonBlockingWait()) asyncExternalCalls(workload, workload.externalCallCount(), 0L, arrivalNanos)
      else externalCalls(workload, workload.externalCallCount(), 0L)
    }

  private def fanOutCalls(workload: Workload, arrivalNanos: Long): ZIO[Any, Throwable, Long] = {
    val calls = (0 until workload.externalCallCount()).map(_ => workload.external().callAsync()).toList
    val parallel = ZIO.foreachPar(calls) { call =>
      ZIO.fromCompletionStage(call.completion()).map(value => value.longValue())
    }.map((values: Iterable[Long]) => values.sum)
    val cancellable = parallel.onInterrupt(ZIO.succeed(calls.foreach(_.cancel())))
    if (workload.timeoutNanos() == 0L) cancellable
    else {
      val remaining = workload.timeoutNanos() - (System.nanoTime() - arrivalNanos)
      if (remaining <= 0L) {
        ZIO.succeed(calls.foreach(_.cancel())) *> ZIO.fail(new RequestTimedOutException())
      } else {
        cancellable.timeoutFail(new RequestTimedOutException())(java.time.Duration.ofNanos(remaining))
      }
    }
  }

  private def externalCalls(workload: Workload, left: Int, acc: Long): ZIO[Any, Throwable, Long] =
    if (left <= 0) ZIO.succeed(acc)
    else ZIO.attempt(workload.external().call()).flatMap { waited =>
      externalCalls(workload, left - 1, acc + waited)
    }

  private def asyncExternalCalls(
      workload: Workload,
      left: Int,
      acc: Long,
      arrivalNanos: Long
  ): ZIO[Any, Throwable, Long] = {
    val sequential =
      if (left <= 0) ZIO.succeed(acc)
      else {
        val call = workload.external().callAsync()
        ZIO.fromCompletionStage(call.completion()).map(_.longValue()).flatMap { waited =>
          asyncExternalCalls(workload, left - 1, acc + waited, arrivalNanos)
        }.onInterrupt(ZIO.succeed(call.cancel()))
      }
    if (workload.timeoutNanos() == 0L) sequential
    else {
      val remaining = workload.timeoutNanos() - (System.nanoTime() - arrivalNanos)
      if (remaining <= 0L) ZIO.fail(new RequestTimedOutException())
      else sequential.timeoutFail(new RequestTimedOutException())(java.time.Duration.ofNanos(remaining))
    }
  }

  override def close(): Unit = pool.shutdown()
}
