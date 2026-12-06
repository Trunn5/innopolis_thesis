package com.innopolis.thesis.benchmark.future

import com.innopolis.thesis.benchmark.harness.{ConcurrencyModel, CpuWork, Deadlines, ResultSink, WorkerBuffer, Workload}

import java.util.concurrent.{CountDownLatch, Executors, ThreadFactory}
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.{ExecutionContext, Future}
import scala.util.{Failure, Success}

/**
 * Each request is a Future on a fixed pool. stub.call() blocks that pool thread.
 * scala.concurrent.blocking is not used, so the pool does not grow.
 */
final class FutureModel(poolSize: Int) extends ConcurrencyModel {
  if (poolSize < 1) throw new IllegalArgumentException("pool-size must be >= 1")

  private val threadId = new AtomicInteger()
  private val pool = Executors.newFixedThreadPool(poolSize, new ThreadFactory {
    override def newThread(task: Runnable): Thread = {
      val thread = new Thread(task, "scala-future-" + threadId.incrementAndGet())
      thread.setDaemon(true)
      thread
    }
  })
  private implicit val ec: ExecutionContext = ExecutionContext.fromExecutor(pool)

  override def name(): String = "scala-future"

  override def run(workers: Int, deadlineNanos: Long, workload: Workload, sink: ResultSink): Unit = {
    val done = new CountDownLatch(workers)
    var i = 0
    while (i < workers) {
      val buffer = new WorkerBuffer()
      loop(deadlineNanos, workload, buffer).onComplete { _ =>
        buffer.flushTo(sink)
        done.countDown()
      }
      i += 1
    }
    Deadlines.await(done, deadlineNanos)
  }

  private def loop(deadlineNanos: Long, workload: Workload, buffer: WorkerBuffer): Future[Unit] = {
    if (System.nanoTime() >= deadlineNanos) Future.successful(())
    else {
      val start = System.nanoTime()
      handle(workload).transformWith {
        case Success(waitNanos) =>
          buffer.recordSuccess(System.nanoTime() - start, waitNanos)
          loop(deadlineNanos, workload, buffer)
        case Failure(_) =>
          buffer.recordFailure()
          loop(deadlineNanos, workload, buffer)
      }
    }
  }

  private def handle(workload: Workload): Future[Long] =
    Future {
      CpuWork.run(workload.computeIterations())
    }.flatMap { _ =>
      externalCalls(workload, workload.externalCallCount(), 0L)
    }

  private def externalCalls(workload: Workload, left: Int, acc: Long): Future[Long] =
    if (left <= 0) Future.successful(acc)
    else Future {
      workload.external().call()
    }.flatMap(waited => externalCalls(workload, left - 1, acc + waited))

  override def close(): Unit = pool.shutdown()
}
