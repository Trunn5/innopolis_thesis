package com.innopolis.thesis.benchmark.zio

import com.innopolis.thesis.benchmark.harness.{ConcurrencyModel, CpuWork, Deadlines, ResultSink, WorkerBuffer, Workload}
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
        val start = System.nanoTime()
        handle(workload).exit.flatMap {
          case Exit.Success(waitNanos) =>
            ZIO.succeed(buffer.recordSuccess(System.nanoTime() - start, waitNanos))
          case Exit.Failure(_) =>
            ZIO.succeed(buffer.recordFailure())
        } *> loop(deadlineNanos, workload, buffer)
      }
    }

  private def handle(workload: Workload): ZIO[Any, Throwable, Long] =
    ZIO.attempt(CpuWork.run(workload.computeIterations())) *>
      externalCalls(workload, workload.externalCallCount(), 0L)

  private def externalCalls(workload: Workload, left: Int, acc: Long): ZIO[Any, Throwable, Long] =
    if (left <= 0) ZIO.succeed(acc)
    else ZIO.attempt(workload.external().call()).flatMap { waited =>
      externalCalls(workload, left - 1, acc + waited)
    }

  override def close(): Unit = pool.shutdown()
}
