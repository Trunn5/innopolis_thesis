package com.innopolis.thesis.benchmark.future

import com.innopolis.thesis.benchmark.harness.{ConcurrencyModel, CpuWork, Deadlines, RequestTimedOutException, ResultSink, StubExternalService, WorkerBuffer, Workload}

import java.util.concurrent.{CompletionException, ConcurrentLinkedQueue, CountDownLatch, Executors, ScheduledExecutorService, ThreadFactory, TimeUnit}
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.{ExecutionContext, Future, Promise}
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
  private val timer: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()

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
      handle(workload, buffer, start).transformWith {
        case Success(waitNanos) =>
          buffer.recordSuccess(System.nanoTime() - start, waitNanos)
          loop(deadlineNanos, workload, buffer)
        case Failure(error) =>
          if (isTimeout(error)) buffer.recordTimeout() else buffer.recordFailure()
          loop(deadlineNanos, workload, buffer)
      }
    }
  }

  private def handle(workload: Workload, buffer: WorkerBuffer, arrivalNanos: Long): Future[Long] =
    Future {
      CpuWork.run(workload.computeIterations(), buffer)
    }.flatMap { _ =>
      if (workload.fanOut()) fanOutCalls(workload, arrivalNanos)
      else if (workload.nonBlockingWait()) asyncExternalCallsWithTimeout(workload, arrivalNanos)
      else externalCalls(workload, workload.externalCallCount(), 0L)
    }

  private def fanOutCalls(workload: Workload, arrivalNanos: Long): Future[Long] = {
    val calls = (0 until workload.externalCallCount()).map(_ => workload.external().callAsync()).toList
    val all = Future.sequence(calls.map(awaitCall)).map(_.map(_.longValue()).sum)
    if (workload.timeoutNanos() == 0L) all
    else {
      val remaining = workload.timeoutNanos() - (System.nanoTime() - arrivalNanos)
      if (remaining <= 0L) {
        calls.foreach(_.cancel())
        Future.failed(new RequestTimedOutException())
      } else {
        val timeout = Promise[Long]()
        val scheduled = timer.schedule(
          new Runnable {
            override def run(): Unit = timeout.tryFailure(new RequestTimedOutException())
          },
          remaining,
          TimeUnit.NANOSECONDS
        )
        val result = Future.firstCompletedOf(List(all, timeout.future))
        result.onComplete {
          case Failure(_: RequestTimedOutException) => calls.foreach(_.cancel())
          case _ => ()
        }
        result.andThen { case _ => scheduled.cancel(false) }
      }
    }
  }

  private def awaitCall(call: StubExternalService#AsyncCall): Future[Long] = {
    val promise = Promise[Long]()
    call.completion().whenComplete { (value: java.lang.Long, error: Throwable) =>
      if (error == null) promise.trySuccess(value.longValue())
      else promise.tryFailure(error)
    }
    promise.future
  }

  private def isTimeout(error: Throwable): Boolean = error match {
    case _: RequestTimedOutException => true
    case wrapped: CompletionException => isTimeout(wrapped.getCause)
    case _ => false
  }

  private def externalCalls(workload: Workload, left: Int, acc: Long): Future[Long] =
    if (left <= 0) Future.successful(acc)
    else Future {
      workload.external().call()
    }.flatMap(waited => externalCalls(workload, left - 1, acc + waited))

  private def asyncExternalCallsWithTimeout(workload: Workload, arrivalNanos: Long): Future[Long] = {
    // The timeout callback and the sequential continuation can run concurrently.
    // A mutable ListBuffer would make cancellation bookkeeping racy at the
    // boundary where the next call is being registered.
    val calls = new ConcurrentLinkedQueue[StubExternalService#AsyncCall]()
    val all = asyncExternalCalls(workload, workload.externalCallCount(), 0L, calls)
    if (workload.timeoutNanos() == 0L) all
    else {
      val remaining = workload.timeoutNanos() - (System.nanoTime() - arrivalNanos)
      if (remaining <= 0L) {
        cancelCalls(calls)
        Future.failed(new RequestTimedOutException())
      } else {
        val timeout = Promise[Long]()
        val scheduled = timer.schedule(
          new Runnable {
            override def run(): Unit = timeout.tryFailure(new RequestTimedOutException())
          },
          remaining,
          TimeUnit.NANOSECONDS
        )
        val result = Future.firstCompletedOf(List(all, timeout.future))
        result.onComplete {
          case Failure(_: RequestTimedOutException) => cancelCalls(calls)
          case _ => ()
        }
        result.andThen { case _ => scheduled.cancel(false) }
      }
    }
  }

  private def asyncExternalCalls(
      workload: Workload,
      left: Int,
      acc: Long,
      calls: ConcurrentLinkedQueue[StubExternalService#AsyncCall]
  ): Future[Long] =
    if (left <= 0) Future.successful(acc)
    else {
      val call = workload.external().callAsync()
      calls.add(call)
      awaitCall(call).flatMap(waited => asyncExternalCalls(workload, left - 1, acc + waited, calls))
    }

  private def cancelCalls(calls: ConcurrentLinkedQueue[StubExternalService#AsyncCall]): Unit = {
    val iterator = calls.iterator()
    while (iterator.hasNext) iterator.next().cancel()
  }

  override def close(): Unit = {
    timer.shutdownNow()
    pool.shutdown()
  }
}
